package vn.doancnpm.checkout.infrastructure;
import static vn.doancnpm.checkout.domain.CheckoutProblem.Code.*;
import static vn.doancnpm.capacity.domain.PlannerModel.*;
import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import vn.doancnpm.checkout.application.CheckoutPolicy;
import vn.doancnpm.checkout.domain.CheckoutProblem;
import vn.doancnpm.common.compatibility.SchemaCompatibility;
/** Only actual server payment deadline derives P03 planning; client hypothetical anchors never enter. */
public final class ScheduledCakeContract {
    private ScheduledCakeContract(){}
    public static Map<String,Object> scope(CheckoutStore store,CheckoutPolicy.Settings s,boolean lock){try{new SchemaCompatibility().requireScheduledAdmission(store.jdbc());}catch(IllegalStateException e){throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);}var rows=store.jdbc().queryForList("SELECT * FROM scheduled_cake_scopes WHERE scope_id=? AND contract='DEMO_P03_1' AND created_at<=clock_timestamp() AND valid_until>clock_timestamp() AND revoked_at IS NULL"+(lock?" FOR SHARE":""),s.scope());if(rows.size()!=1)throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);return rows.getFirst();}
    public static void validateOperationalPlans(Bundle bundle){for(var plan:bundle.plans())for(var task:plan.tasks()){if(task.predecessors().stream().anyMatch(e->e.maxWaitSeconds()!=null&&e.maxWaitSeconds()==0))throw new CheckoutProblem(UNSUPPORTED_PRODUCT);var staff=task.needs().stream().filter(n->n.kind()==ResourceKind.STAFF).toList();if(staff.size()>1||staff.size()==1&&(staff.getFirst().fromOffset()!=0||staff.getFirst().untilOffset()!=task.durationSeconds()||staff.getFirst().units()!=1))throw new CheckoutProblem(UNSUPPORTED_PRODUCT);}}
    public static void verified(CheckoutStore store,Authentication auth){if(!(auth.getPrincipal() instanceof vn.doancnpm.identity.security.IdentityPrincipal p)||!Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE' AND email_verified_at IS NOT NULL AND security_epoch=?)",Boolean.class,p.id(),p.securityEpoch())))throw new CheckoutProblem(FORBIDDEN);}
    public static boolean marked(CheckoutStore store,CheckoutPolicy.Settings s,Bundle bundle,boolean lock){if(bundle.policy().p03()!=null)throw new CheckoutProblem(UNSUPPORTED_PRODUCT);boolean cake=bundle.plans().stream().anyMatch(p->p.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE);if(!cake)return false;if(!Boolean.TRUE.equals(store.jdbc().queryForObject("SELECT to_regclass(current_schema()||'.scheduled_cake_plans') IS NOT NULL",Boolean.class)))throw new CheckoutProblem(UNSUPPORTED_PRODUCT);var enrollment=scope(store,s,lock);if(store.jdbc().queryForList("SELECT plan_id FROM scheduled_cake_plans WHERE plan_id=? AND scope_id=? AND enrollment_id=?",bundle.versionId(),s.scope(),enrollment.get("id")).size()!=1)throw new CheckoutProblem(UNSUPPORTED_PRODUCT);return true;}
    public static void mark(CheckoutStore store,CheckoutPolicy.Settings s,Bundle bundle){var e=scope(store,s,true);if(((java.sql.Timestamp)e.get("valid_until")).toInstant().isBefore(bundle.validUntil()))throw new CheckoutProblem(CONFIGURATION_UNAVAILABLE);store.jdbc().update("INSERT INTO scheduled_cake_plans VALUES(?,?,?)",bundle.versionId(),s.scope(),e.get("id"));}
    public static boolean hasCake(CheckoutSnapshot.Frame f){return f.input().items().stream().anyMatch(i->i.kind()==ProductKind.SCHEDULED_CUSTOM_CAKE);}
    public static void requireCake(CheckoutSnapshot.Frame f){if(!hasCake(f))throw new CheckoutProblem(UNSUPPORTED_PRODUCT);}
    public static P03Gate gate(CheckoutSnapshot.Frame frame,Instant deadline,Instant earliest){return hasCake(frame)?new P03Gate(HypotheticalAnchor.PAYMENT_DEADLINE_BOUND,deadline,earliest,frame.bundle().versionId()):null;}
    public static Map<String,Object> orderSnapshot(CheckoutSnapshot.Frame f,Instant deadline,Instant first){return Map.of("contract","DEMO_P03_1","paymentDeadline",deadline.toString(),"firstWorkAt",first.toString(),"minimumNoticeSeconds",86400);}
    public static void admission(CheckoutStore store,CheckoutPolicy.Settings s,UUID order,CheckoutSnapshot.Frame f,Instant deadline,Instant first){if(!hasCake(f))return;marked(store,s,f.bundle(),true);store.jdbc().update("INSERT INTO scheduled_cake_orders VALUES(?,?,?,?,?)",order,s.scope(),f.bundle().versionId(),java.sql.Timestamp.from(deadline),java.sql.Timestamp.from(first));}
}
