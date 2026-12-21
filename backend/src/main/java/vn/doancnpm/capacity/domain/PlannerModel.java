package vn.doancnpm.capacity.domain;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Bounded immutable trusted E inputs. None of these types is a customer request or a live publisher. */
public final class PlannerModel {
    private PlannerModel() {}
    public static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    public static final long MAX_HORIZON=31L*86400;
    public enum Status { CANDIDATE_FOUND, NO_CANDIDATE_FOUND, SEARCH_LIMIT_REACHED, DATA_UNAVAILABLE, POLICY_BLOCKED }
    public enum ProductKind { MADE_TO_ORDER_DRINK, FINISHED_STOCK_CAKE, SCHEDULED_CUSTOM_CAKE }
    public enum ResourceKind { STAFF, STATION, MACHINE, COOLING, STORAGE, PACKING, HANDOFF }
    public enum MaterialKind { INGREDIENT, FINISHED }
    public enum UseClass { MATERIAL, PACKAGING }
    public enum SelectionKind { OPTION, TEXT_PRESENT }
    public enum UnitModel { EXCLUSIVE, INDEPENDENT_UNITS }
    public enum WindowMeaning { READY_AT_START_USABLE_THROUGH_END }
    public enum HypotheticalAnchor { PAID_EVENT_FIXTURE, ORDER_EVENT_FIXTURE, PAYMENT_DEADLINE_BOUND }

    public static <T> List<T> bounded(List<T> values,int max) {
        if(values==null||values.size()>max||values.stream().anyMatch(Objects::isNull)) throw PlannerProblem.evidence();
        return List.copyOf(values);
    }
    public static <T> void unique(List<T> values) { if(new HashSet<>(values).size()!=values.size()) throw PlannerProblem.evidence(); }
    public static void present(Object value) { if(value==null) throw PlannerProblem.evidence(); }
    public static void finite(Instant value){
        present(value);try{if(value.getNano()%1000!=0||value.atZone(ZONE).getYear()<2000||value.atZone(ZONE).getYear()>9999)throw PlannerProblem.evidence();}
        catch(DateTimeException unsupported){throw PlannerProblem.evidence();}
    }
    public static void interval(Instant from,Instant until) {
        finite(from);finite(until);
        if(!until.isAfter(from)||Duration.between(from,until).compareTo(Duration.ofSeconds(MAX_HORIZON))>0)throw PlannerProblem.evidence();
    }
    public static BigDecimal quantity(String value) {
        if(value==null||value.length()>25||!value.matches("(0|[1-9][0-9]{0,17})(\\.[0-9]{1,6})?")) throw PlannerProblem.evidence();
        return exact(new BigDecimal(value));
    }
    public static BigDecimal exact(BigDecimal value) {
        if(value==null||value.signum()<0||value.scale()>6||value.compareTo(new BigDecimal("999999999999999999.999999"))>0) throw PlannerProblem.evidence();
        return value;
    }
    public static String plain(BigDecimal value) { return exact(value).stripTrailingZeros().toPlainString(); }
    public record Window(Instant start,Instant end) {
        public Window { interval(start,end);if(!end.equals(start.plusSeconds(1800))) throw PlannerProblem.evidence(); }
    }
    public record Material(MaterialKind kind,UUID masterId,UUID unitId) {
        public Material {present(kind);present(masterId);present(unitId);}
    }
    public record Choice(UUID valueId,int quantity) {
        public Choice {present(valueId);if(quantity<1||quantity>20)throw PlannerProblem.evidence();}
    }
    public record Signature(UUID variantId,UUID recipeVersionId,List<Choice> choices,List<UUID> textGroups) {
        public Signature {
            present(variantId);choices=bounded(choices,100);textGroups=bounded(textGroups,10);
            unique(choices.stream().map(Choice::valueId).toList());unique(textGroups);
            choices=choices.stream().sorted(Comparator.comparing(c->c.valueId().toString())).toList();
            textGroups=textGroups.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        }
    }
    public record Skill(UUID id,int level) {public Skill{present(id);if(level<1||level>100)throw PlannerProblem.evidence();}}
    public record Need(UUID id,UUID continuity,ResourceKind kind,int units,long fromOffset,long untilOffset,List<UUID> candidates,List<Skill> skills) {
        public Need {
            present(id);present(kind);candidates=bounded(candidates,100);skills=bounded(skills,20);unique(candidates);unique(skills.stream().map(Skill::id).toList());
            if(candidates.isEmpty()||units<1||units>1000||fromOffset<0||untilOffset<=fromOffset||untilOffset>MAX_HORIZON
                ||kind==ResourceKind.STAFF&&(units!=1||skills.isEmpty())||kind!=ResourceKind.STAFF&&!skills.isEmpty())throw PlannerProblem.evidence();
            candidates=candidates.stream().sorted(Comparator.comparing(UUID::toString)).toList();
        }
    }
    public record Edge(UUID predecessor,Long maxWaitSeconds) {
        public Edge {present(predecessor);if(maxWaitSeconds!=null&&(maxWaitSeconds<0||maxWaitSeconds>MAX_HORIZON))throw PlannerProblem.evidence();}
    }
    public record Task(UUID id,String stage,long durationSeconds,List<Edge> predecessors,List<Need> needs) {
        public Task {
            present(id);if(stage==null||!stage.matches("[A-Z][A-Z0-9_]{0,31}")||durationSeconds<1||durationSeconds>MAX_HORIZON)throw PlannerProblem.evidence();
            predecessors=bounded(predecessors,40);needs=bounded(needs,10);unique(predecessors.stream().map(Edge::predecessor).toList());unique(needs.stream().map(Need::id).toList());
            if(needs.isEmpty()||needs.stream().anyMatch(n->n.untilOffset()>durationSeconds))throw PlannerProblem.evidence();
        }
    }
    public record Use(Material material,String amount,UUID taskId,UseClass useClass) {
        public Use {present(material);present(taskId);present(useClass);if(quantity(amount).signum()==0)throw PlannerProblem.evidence();amount=plain(quantity(amount));}
    }
    /** An explicit empty uses list is reviewed zero; an absent Supplement is missing. */
    public record Supplement(UUID selectionId,SelectionKind kind,List<Use> uses) {
        public Supplement {present(selectionId);present(kind);uses=bounded(uses,100);}
    }
    public record Plan(UUID versionId,UUID evidenceRef,Signature signature,ProductKind kind,UUID recipeTaskId,List<Task> tasks,
                       List<Use> baseUses,List<Supplement> supplements,Long freshnessSeconds) {
        public Plan {
            present(versionId);present(evidenceRef);present(signature);present(kind);
            tasks=bounded(tasks,40);baseUses=bounded(baseUses,100);supplements=bounded(supplements,110);
            unique(tasks.stream().map(Task::id).toList());
            unique(supplements.stream().map(s->s.kind()+":"+s.selectionId()).toList());
            if(tasks.isEmpty()
                ||kind==ProductKind.FINISHED_STOCK_CAKE&&recipeTaskId!=null||kind!=ProductKind.FINISHED_STOCK_CAKE&&recipeTaskId==null
                ||freshnessSeconds!=null&&(freshnessSeconds<1||freshnessSeconds>MAX_HORIZON))throw PlannerProblem.evidence();
            var ids=new HashSet<>(tasks.stream().map(Task::id).toList());
            if(recipeTaskId!=null&&!ids.contains(recipeTaskId))throw PlannerProblem.evidence();
            for(var t:tasks)for(var e:t.predecessors())if(!ids.contains(e.predecessor())||e.predecessor().equals(t.id()))throw PlannerProblem.evidence();
            var allUses=new ArrayList<>(baseUses);supplements.forEach(s->allUses.addAll(s.uses()));
            if(allUses.stream().anyMatch(u->!ids.contains(u.taskId())||u.material().kind()!=MaterialKind.INGREDIENT
                ||kind==ProductKind.FINISHED_STOCK_CAKE&&u.useClass()!=UseClass.PACKAGING))throw PlannerProblem.evidence();
            topological(tasks); // Reject cycles before any search or source expansion.
        }
    }
    public static List<Task> topological(List<Task> tasks) {
        var pending=new ArrayList<>(tasks);pending.sort(Comparator.comparing(t->t.id().toString()));
        var done=new HashSet<UUID>();var result=new ArrayList<Task>();
        while(!pending.isEmpty()){
            Task next=pending.stream().filter(t->t.predecessors().stream().allMatch(e->done.contains(e.predecessor()))).findFirst().orElseThrow(PlannerProblem::evidence);
            result.add(next);done.add(next.id());pending.remove(next);
        }
        return List.copyOf(result);
    }
    public record P03Gate(HypotheticalAnchor anchorKind,Instant anchorAt,Instant releasedAt,UUID evidenceRef) {
        public P03Gate {present(anchorKind);finite(anchorAt);finite(releasedAt);present(evidenceRef);if(releasedAt.isBefore(anchorAt))throw PlannerProblem.evidence();}
    }
    public record Policy(UUID versionId,UUID evidenceRef,Instant productionNotBefore,long searchStepSeconds,int maxCandidates,int searchBudget,
                         WindowMeaning windowMeaning,List<Need> handoff,P03Gate p03) {
        public Policy {
            present(versionId);present(evidenceRef);finite(productionNotBefore);present(windowMeaning);
            handoff=bounded(handoff,10);unique(handoff.stream().map(Need::id).toList());
            if(handoff.isEmpty()||handoff.stream().anyMatch(n->n.untilOffset()>1800))throw PlannerProblem.evidence();
            if(searchStepSeconds<1||searchStepSeconds>3600||maxCandidates<1||maxCandidates>48||searchBudget<1||searchBudget>100000)throw PlannerProblem.evidence();
        }
    }
    public record StockCoverage(Material material,Instant from,Instant until,UUID evidenceRef) {
        public StockCoverage {present(material);interval(from,until);present(evidenceRef);}
    }
    public record ResourceAttestation(UUID resourceId,ResourceKind kind,int units,UnitModel model,UUID evidenceRef) {
        public ResourceAttestation {present(resourceId);present(kind);present(model);present(evidenceRef);if(units<1||units>1000||model==UnitModel.EXCLUSIVE&&units!=1||kind==ResourceKind.STAFF&&(units!=1||model!=UnitModel.EXCLUSIVE))throw PlannerProblem.evidence();}
    }
    public record Bundle(UUID scopeId,UUID versionId,UUID evidenceRef,Instant validFrom,Instant validUntil,Policy policy,
                         List<Plan> plans,List<StockCoverage> stockCoverage,List<ResourceAttestation> resources) {
        public Bundle {
            present(scopeId);present(versionId);present(evidenceRef);interval(validFrom,validUntil);present(policy);
            plans=bounded(plans,20);stockCoverage=bounded(stockCoverage,200);resources=bounded(resources,100);
            unique(plans.stream().map(Plan::signature).toList());unique(plans.stream().map(Plan::versionId).toList());
            unique(stockCoverage.stream().map(StockCoverage::material).toList());unique(resources.stream().map(ResourceAttestation::resourceId).toList());
        }
        @Override public String toString(){return "PlannerBundle[restricted]";}
    }
    public record RecipeLine(Material material,String quantity) {public RecipeLine{present(material);if(PlannerModel.quantity(quantity).signum()==0)throw PlannerProblem.evidence();}}
    public record Item(Signature signature,ProductKind kind,int quantity,List<RecipeLine> recipe) {
        public Item {present(signature);present(kind);recipe=bounded(recipe,200);if(quantity<1||quantity>10)throw PlannerProblem.evidence();}
    }
    public record Segment(Instant from,Instant until,int units) {public Segment{interval(from,until);if(units<0||units>1000)throw PlannerProblem.evidence();}}
    public record Qualification(UUID skillId,int level,Instant from,Instant until) {public Qualification{present(skillId);interval(from,until);if(level<1||level>100)throw PlannerProblem.evidence();}}
    public record Resource(UUID id,UUID physicalRef,ResourceKind kind,int units,List<Segment> capacity,List<Segment> occupied,List<Qualification> qualifications) {
        public Resource {present(id);present(physicalRef);present(kind);capacity=bounded(capacity,1000);occupied=bounded(occupied,100);qualifications=bounded(qualifications,20);if(units<1||units>1000||kind==ResourceKind.STAFF&&units!=1||capacity.stream().anyMatch(s->s.units()>units))throw PlannerProblem.evidence();}
    }
    public record Lot(UUID id,Material material,String remaining,Instant expiresAt,Instant qcUntil,boolean usable) {
        public Lot {present(id);present(material);remaining=plain(quantity(remaining));finite(expiresAt);if(qcUntil!=null)finite(qcUntil);if(usable&&qcUntil==null)throw PlannerProblem.evidence();}
    }
    public record Input(Instant asOf,Instant horizonFrom,Instant horizonUntil,Bundle bundle,List<Item> items,List<Resource> resources,List<Lot> lots,List<Segment> service) {
        public Input {
            finite(asOf);interval(horizonFrom,horizonUntil);present(bundle);items=bounded(items,20);resources=bounded(resources,100);lots=bounded(lots,500);service=bounded(service,100);
            unique(resources.stream().map(Resource::id).toList());unique(resources.stream().map(Resource::physicalRef).toList());unique(lots.stream().map(Lot::id).toList());
            if(items.isEmpty()||items.stream().mapToInt(Item::quantity).sum()>50)throw PlannerProblem.evidence();
        }
        @Override public String toString(){return "PlannerInput[restricted]";}
    }
}
