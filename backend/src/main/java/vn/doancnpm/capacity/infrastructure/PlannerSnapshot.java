package vn.doancnpm.capacity.infrastructure;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.doancnpm.capacity.application.*;
import vn.doancnpm.capacity.domain.*;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.catalog.application.*;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.inventory.application.InventoryPolicy;
import vn.doancnpm.inventory.domain.InventoryProblem;
import vn.doancnpm.inventory.infrastructure.InventoryStore;
import vn.doancnpm.resources.application.ResourcePolicy;
import vn.doancnpm.resources.domain.*;
import vn.doancnpm.resources.infrastructure.ResourceStore;
import static vn.doancnpm.capacity.domain.PlannerModel.*;

/** One scalar SQL MVCC adapter. Reuses validated Catalog/Calendar/authority logic without nesting B2 services. */
@Repository
public class PlannerSnapshot {
    public record Captured(Instant asOf,String snapshot,String cartVersion,boolean catalogChanged,String revisionDigest,Status status,Input input) {}
    private final JdbcTemplate jdbc;private final IdentityWriteFence identity;private final CartStore carts;private final CatalogSelectionService catalog;
    private final PlannerEvidenceSource evidence;private final InventoryPolicy inventoryPolicy;private final ResourcePolicy resourcePolicy;
    private final InventoryStore inventory;private final ResourceStore resources;
    public PlannerSnapshot(JdbcTemplate jdbc,IdentityWriteFence identity,CartStore carts,CatalogSelectionService catalog,PlannerEvidenceSource evidence,
                           InventoryPolicy inventoryPolicy,ResourcePolicy resourcePolicy,InventoryStore inventory,ResourceStore resources){
        this.jdbc=jdbc;this.identity=identity;this.carts=carts;this.catalog=catalog;this.evidence=evidence;this.inventoryPolicy=inventoryPolicy;this.resourcePolicy=resourcePolicy;this.inventory=inventory;this.resources=resources;
    }
    public Captured capture(Authentication auth,CapacityPlanner.Request request){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw new IllegalStateException("Planner snapshot requires read-only RR");
        jdbc.execute("SET TRANSACTION READ ONLY");
        var first=jdbc.queryForMap("SELECT clock_timestamp() at,pg_current_snapshot()::text snapshot,current_setting('transaction_isolation') isolation,current_setting('transaction_read_only') readonly");
        if(!"repeatable read".equals(first.get("isolation"))||!"on".equals(first.get("readonly")))throw new IllegalStateException("Planner snapshot isolation unavailable");
        Instant at=time(first.get("at"));String snapshot=(String)first.get("snapshot");String version="0";boolean changed=false;var revisions=new ArrayList<String>();
        try{
            identity.requirePermission(auth,"CHECKOUT_OWN_CREATE");UUID actor=identity.actor(auth);
            var cart=carts.find(actor,null);
            if(cart==null||!cart.id().equals(request.cartId())||!actor.equals(cart.userId()))throw new PlannerProblem(PlannerProblem.Code.NOT_FOUND);
            version=Long.toString(cart.version());revisions.add("cart:"+cart.id()+":"+version);
            if(!cart.expiresAt().isAfter(at)||cart.version()!=request.expectedCartVersion())return captured(at,snapshot,version,false,revisions,Status.DATA_UNAVAILABLE,null);
            // Bound rows before decoding. The active authenticated cart is derived from the principal, never the supplied ID.
            var rows=jdbc.queryForList("SELECT variant_id,quantity,canonical_selection::text selection,last_snapshot::text saved FROM cart_items WHERE cart_id=? ORDER BY id LIMIT 21",cart.id());
            if(rows.isEmpty()||rows.size()>20)return captured(at,snapshot,version,false,revisions,Status.DATA_UNAVAILABLE,null);
            var items=new ArrayList<Item>();long total=0;int count=0;
            for(var row:rows){
                int quantity=((Number)row.get("quantity")).intValue();count=Math.addExact(count,quantity);if(quantity<1||quantity>10||count>50)throw PlannerProblem.evidence();
                var selection=carts.decode((String)row.get("selection"),CartSelection.class);
                selection=CartSelection.of(selection.variantId(),selection.choices(),selection.texts());
                if(!selection.variantId().equals(row.get("variant_id")))throw PlannerProblem.evidence();
                boundCatalog(selection.variantId());
                // This REQUIRED RR preview joins this exact connection; unlike B2 outermost read boundaries it is composable.
                var price=catalog.preview(selection.variantId(),selection.choices(),selection.texts());
                total=Money.add(total,Money.multiply(Money.parse(price.unitPriceVnd()),quantity));
                var saved=carts.decode((String)row.get("saved"),CatalogSelectionService.PriceSnapshot.class);
                changed|=!carts.json(price).equals(carts.json(saved));
                var signature=new Signature(selection.variantId(),price.recipeVersionId(),price.options().stream().map(c->new Choice(c.valueId(),c.quantity())).toList(),price.texts().stream().map(CatalogSelectionService.SelectedText::groupId).toList());
                var kind=ProductKind.valueOf(price.type().name());var recipe=new ArrayList<RecipeLine>();
                if(kind!=ProductKind.FINISHED_STOCK_CAKE){
                    var lines=jdbc.queryForList("SELECT l.ingredient_id,l.quantity,i.unit_id,i.active,v.status FROM recipe_lines l JOIN recipe_versions v ON v.id=l.recipe_version_id JOIN ingredients i ON i.id=l.ingredient_id WHERE l.recipe_version_id=? ORDER BY l.ingredient_id LIMIT 201",price.recipeVersionId());
                    if(lines.isEmpty()||lines.size()>200)throw PlannerProblem.evidence();
                    for(var line:lines){if(!Boolean.TRUE.equals(line.get("active"))||!"PUBLISHED".equals(line.get("status")))throw PlannerProblem.evidence();recipe.add(new RecipeLine(new Material(MaterialKind.INGREDIENT,(UUID)line.get("ingredient_id"),(UUID)line.get("unit_id")),plain((BigDecimal)line.get("quantity"))));}
                }
                items.add(new Item(signature,kind,quantity,recipe));revisions.add("selection:"+CartSelection.hash(carts.json(price)));revisions.add("recipe:"+CartSelection.hash(carts.json(recipe)));
            }
            var fixed=evidence.scopes();if(fixed.isEmpty())return captured(at,snapshot,version,changed,revisions,Status.POLICY_BLOCKED,null);
            var scopes=fixed.get();var inv=inventoryPolicy.require();var res=resourcePolicy.require();
            if(!scopes.inventory().equals(inv.fixedScope())||!scopes.resources().equals(res.fixedScope()))throw new PlannerProblem(PlannerProblem.Code.FORBIDDEN);
            inventory.requireGrant(actor,scopes.inventory(),"B2_AVAILABILITY_READ");resources.grant(actor,scopes.resources(),"B2_AVAILABILITY_READ");
            var attested=evidence.load(scopes);if(attested.isEmpty())return captured(at,snapshot,version,changed,revisions,Status.POLICY_BLOCKED,null);
            var bundle=attested.get();if(!bundle.scopeId().equals(scopes.resources()))throw new PlannerProblem(PlannerProblem.Code.FORBIDDEN);
            revisions.add("evidence:"+CartSelection.hash(carts.json(bundle)));
            // Missing unapproved P03 timing or P01 freshness is policy-blocked even when other sources are absent.
            if(items.stream().anyMatch(i->i.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE)&&bundle.policy().p03()==null)return captured(at,snapshot,version,changed,revisions,Status.POLICY_BLOCKED,null);
            if(items.stream().anyMatch(i->i.kind()==ProductKind.MADE_TO_ORDER_DRINK&&bundle.plans().stream().anyMatch(p->p.signature().equals(i.signature())&&p.freshnessSeconds()==null)))return captured(at,snapshot,version,changed,revisions,Status.POLICY_BLOCKED,null);
            var needed=BoundedPlanner.materials(bundle,items);
            var lots=lots(needed,scopes.inventory(),inv.finishedUnitId(),revisions);
            var service=resources.calendar(scopes.resources(),"SERVICE",null);if(service==null)throw PlannerProblem.evidence();
            revisions.add("service:"+carts.json(service.root()));
            var resourceRows=resourceInputs(bundle,items,scopes.resources(),request.horizonFrom(),request.horizonUntil(),revisions);
            var input=new Input(at,request.horizonFrom(),request.horizonUntil(),bundle,items,resourceRows,lots,segments(service.segments()));
            return captured(at,snapshot,version,changed,revisions,null,input);
        }catch(AccessDeniedException denied){throw new PlannerProblem(PlannerProblem.Code.FORBIDDEN);}
        catch(InventoryProblem problem){if(problem.code()==InventoryProblem.Code.FORBIDDEN)throw new PlannerProblem(PlannerProblem.Code.FORBIDDEN);return captured(at,snapshot,version,changed,revisions,problem.code()==InventoryProblem.Code.CONFIGURATION_UNAVAILABLE?Status.POLICY_BLOCKED:Status.DATA_UNAVAILABLE,null);}
        catch(ResourceProblem problem){if(problem.code()==ResourceProblem.Code.FORBIDDEN)throw new PlannerProblem(PlannerProblem.Code.FORBIDDEN);return captured(at,snapshot,version,changed,revisions,problem.code()==ResourceProblem.Code.CONFIGURATION_UNAVAILABLE?Status.POLICY_BLOCKED:Status.DATA_UNAVAILABLE,null);}
        catch(PlannerProblem problem){if(problem.code()==PlannerProblem.Code.FORBIDDEN||problem.code()==PlannerProblem.Code.NOT_FOUND)throw problem;return captured(at,snapshot,version,changed,revisions,Status.DATA_UNAVAILABLE,null);}
        catch(CatalogProblem|ArithmeticException|IllegalArgumentException|tools.jackson.core.JacksonException|org.springframework.dao.DataAccessException unavailable){return captured(at,snapshot,version,changed,revisions,Status.DATA_UNAVAILABLE,null);}
    }
    private Captured captured(Instant at,String snapshot,String version,boolean changed,List<String> revisions,Status status,Input input){return new Captured(at,snapshot,version,changed,CartSelection.hash(carts.json(revisions)),status,input);}
    private static Instant time(Object value){return value==null?null:((Timestamp)value).toInstant();}
    private void boundCatalog(UUID variant){
        for(var b:List.of(new Object[]{"option_groups",10},new Object[]{"option_values",500},new Object[]{"option_exclusions",1000})){
            int max=(Integer)b[1];String table=(String)b[0];
            if(jdbc.queryForObject("SELECT count(*) FROM (SELECT 1 FROM "+table+" WHERE variant_id=? LIMIT "+(max+1)+") bounded",Integer.class,variant)>max)throw new PlannerProblem(PlannerProblem.Code.SOURCE_LIMIT);
        }
    }
    private List<Lot> lots(List<Material> needed,UUID scope,UUID finishedUnit,List<String> revisions){
        var result=new ArrayList<Lot>();
        for(var material:needed){
            if(material.kind()==MaterialKind.FINISHED&&!material.unitId().equals(finishedUnit))throw PlannerProblem.evidence();
            var rows=jdbc.queryForList("""
                SELECT l.id,l.unit_id,b.on_hand,b.held,b.committed,b.frozen,b.version balance_version,
                       q.version qc_version,e.outcome,e.valid_until,sl.expires_at,sl.ingredient_id,sl.variant_id,
                       i.active ingredient_active,i.unit_id ingredient_unit,v.active variant_active,p.type,mu.dimension,
                       r.state,ps.receipt_id posted_receipt
                FROM inventory_lots l JOIN inventory_source_lines sl ON sl.id=l.source_line_id
                JOIN inventory_receipts r ON r.id=l.receipt_id LEFT JOIN inventory_posted_sources ps ON ps.receipt_id=r.id
                LEFT JOIN inventory_balances b ON b.lot_id=l.id LEFT JOIN inventory_qc q ON q.lot_id=l.id
                LEFT JOIN inventory_qc_events e ON e.id=q.event_id LEFT JOIN ingredients i ON i.id=sl.ingredient_id
                LEFT JOIN product_variants v ON v.id=sl.variant_id LEFT JOIN products p ON p.id=v.product_id
                LEFT JOIN measurement_units mu ON mu.id=l.unit_id
                WHERE l.scope_id=? AND
                """+(material.kind()==MaterialKind.INGREDIENT?"sl.ingredient_id":"sl.variant_id")+"=? ORDER BY l.id LIMIT 501",scope,material.masterId());
            if(result.size()+rows.size()>500)throw new PlannerProblem(PlannerProblem.Code.SOURCE_LIMIT);
            for(var row:rows){
                if(!material.unitId().equals(row.get("unit_id"))||row.get("on_hand")==null||row.get("qc_version")==null||!"POSTED".equals(row.get("state"))||row.get("posted_receipt")==null)throw PlannerProblem.evidence();
                boolean master=material.kind()==MaterialKind.INGREDIENT?Boolean.TRUE.equals(row.get("ingredient_active"))&&material.unitId().equals(row.get("ingredient_unit")):
                    Boolean.TRUE.equals(row.get("variant_active"))&&"FINISHED_STOCK_CAKE".equals(row.get("type"))&&"COUNT".equals(row.get("dimension"));
                BigDecimal remaining=((BigDecimal)row.get("on_hand")).subtract((BigDecimal)row.get("held")).subtract((BigDecimal)row.get("committed"));
                result.add(new Lot((UUID)row.get("id"),material,plain(remaining),time(row.get("expires_at")),time(row.get("valid_until")),master&&!Boolean.TRUE.equals(row.get("frozen"))&&"ACCEPTED".equals(row.get("outcome"))));
                revisions.add("lot:"+CartSelection.hash(carts.json(row)));
            }
        }
        return List.copyOf(result);
    }
    private List<Resource> resourceInputs(Bundle bundle,List<Item> items,UUID scope,Instant from,Instant until,List<String> revisions){
        var needed=new HashSet<UUID>();bundle.policy().handoff().forEach(n->needed.addAll(n.candidates()));
        for(var item:items){var plan=bundle.plans().stream().filter(p->p.signature().equals(item.signature())).findFirst().orElseThrow(PlannerProblem::evidence);plan.tasks().forEach(t->t.needs().forEach(n->needed.addAll(n.candidates())));}
        if(needed.size()>100)throw PlannerProblem.evidence();var result=new ArrayList<Resource>();int segmentCount=0;
        var production=resources.calendar(scope,"PRODUCTION",null);if(production==null)throw PlannerProblem.evidence();revisions.add("production:"+carts.json(production.root()));
        for(UUID id:needed.stream().sorted(Comparator.comparing(UUID::toString)).toList()){
            var root=resources.resource(id,scope);String kind=(String)root.get("kind");
            var local=resources.calendar(scope,kind.equals("STAFF")?"STAFF_SHIFT":kind.equals("STORAGE")?"STORAGE":"EQUIPMENT",id);
            var occupancy=resources.occupancy(id,scope,from,until);if(local==null||occupancy==null)throw PlannerProblem.evidence();
            var capacity=new ArrayList<Segment>();var points=new ArrayList<>(CalendarMath.boundaries(from,until,List.of(production.segments(),local.segments()),true));
            String account=kind.equals("STAFF")?resources.accountState(id,scope):"CURRENT";
            if(account.equals("UNKNOWN"))throw PlannerProblem.evidence();
            for(int i=0;i<points.size()-1;i++){
                Instant a=points.get(i),b=points.get(i+1);var p=CalendarMath.at(production.segments(),a,b);var l=CalendarMath.at(local.segments(),a,b);
                if(p==null||l==null)throw PlannerProblem.evidence();
                int units=p.units()>0?l.units():0;if(Boolean.TRUE.equals(root.get("frozen"))||!account.equals("CURRENT"))units=0;
                capacity.add(new Segment(a,b,units));
            }
            var qualifications=new ArrayList<Qualification>();
            if(kind.equals("STAFF")){
                var entries=resources.qualifications(id,scope);if(entries==null)throw PlannerProblem.evidence();
                for(var q:entries){Instant a=time(q.get("valid_from")),b=time(q.get("valid_until"));a=a.isBefore(from)?from:a;b=b.isAfter(until)?until:b;
                    if(b.isAfter(a))qualifications.add(new Qualification((UUID)q.get("skill_ref"),((Number)q.get("level")).intValue(),a,b));}
                revisions.add("qualifications:"+CartSelection.hash(carts.json(entries)));
            }
            segmentCount+=capacity.size()+occupancy.segments().size()+qualifications.size();if(segmentCount>2000)throw new PlannerProblem(PlannerProblem.Code.SOURCE_LIMIT);
            result.add(new Resource(id,(UUID)root.get("physical_ref"),ResourceKind.valueOf(kind),((Number)root.get("units")).intValue(),capacity,segments(occupancy.segments()),qualifications));
            revisions.add("resource:"+carts.json(root));revisions.add("calendar:"+carts.json(local.root()));revisions.add("occupancy:"+carts.json(occupancy.publication()));revisions.add("account:"+account);
        }
        return List.copyOf(result);
    }
    private List<Segment> segments(List<ResourceCommand.Segment> values){return values.stream().map(s->new Segment(s.start(),s.end(),s.units())).toList();}
}
