package vn.doancnpm.operations;
import java.util.UUID;
import vn.doancnpm.payment.domain.PaymentProblem;
/** Late review is a retained obligation, never an automatic reschedule or stock credit. */
final class ScheduledCakeTiming {
    private ScheduledCakeTiming(){}
    static boolean installed(OperationsStore store){return Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT to_regclass(current_schema()||'.scheduled_cake_orders') IS NOT NULL",Boolean.class));}
    static void requireReviewWindow(OperationsStore store,UUID order){if(!installed(store))return;if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM scheduled_cake_orders c JOIN checkout_orders o ON o.id=c.order_id JOIN scheduled_cake_plans p ON p.plan_id=c.plan_id JOIN scheduled_cake_scopes s ON s.id=p.enrollment_id WHERE c.order_id=? AND (clock_timestamp()>=c.first_work_at OR s.revoked_at IS NOT NULL OR s.valid_until<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM settlement_applications a WHERE a.order_id=c.order_id AND a.applied_at<c.payment_deadline AND a.applied_at+interval '24 hours'<=o.window_from)))",Boolean.class,order)))throw new PaymentProblem(PaymentProblem.Code.NOT_PAYABLE);}
    static boolean cake(OperationsStore store,UUID order){return installed(store)&&Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM scheduled_cake_orders WHERE order_id=?)",Boolean.class,order));}
    static void requireWorkSchema(OperationsStore store){try{store.schema.requireScheduledWork(store.jdbc);}catch(IllegalStateException e){throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);}}
    static void requireActivePolicy(OperationsStore store,UUID order){
        if(!cake(store,order))return;requireWorkSchema(store);
        if(!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM scheduled_cake_orders c JOIN checkout_orders o ON o.id=c.order_id JOIN scheduled_cake_plans p ON p.plan_id=c.plan_id JOIN scheduled_cake_scopes s ON s.id=p.enrollment_id JOIN settlement_applications a ON a.order_id=c.order_id WHERE c.order_id=? AND s.revoked_at IS NULL AND s.created_at<=clock_timestamp() AND s.valid_until>clock_timestamp() AND a.applied_at<c.payment_deadline AND a.applied_at+interval '24 hours'<=o.window_from)",Boolean.class,order)))throw new PaymentProblem(PaymentProblem.Code.NOT_PAYABLE);
    }
    static boolean policyRequiresReview(OperationsStore store,UUID order){try{requireActivePolicy(store,order);return false;}catch(PaymentProblem e){if(e.code()!=PaymentProblem.Code.NOT_PAYABLE)throw e;return true;}}
    static void requireHandoverWindow(OperationsStore store,UUID order){
        if(!cake(store,order))return;requireActivePolicy(store,order);
        if(!Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT scheduled_cake_time_allowed(a.applied_at,o.window_from,o.window_until,clock_timestamp()) FROM checkout_orders o JOIN settlement_applications a ON a.order_id=o.id WHERE o.id=?",Boolean.class,order)))throw new PaymentProblem(PaymentProblem.Code.NOT_PAYABLE);
    }
    static String reviewSql(OperationsStore store){return installed(store)?" OR EXISTS(SELECT 1 FROM scheduled_cake_orders cake JOIN scheduled_cake_plans cp ON cp.plan_id=cake.plan_id JOIN scheduled_cake_scopes cs ON cs.id=cp.enrollment_id WHERE cake.order_id=o.id AND ((clock_timestamp()>=cake.first_work_at AND NOT EXISTS(SELECT 1 FROM operation_releases released WHERE released.order_id=cake.order_id)) OR cs.revoked_at IS NOT NULL OR cs.valid_until<=clock_timestamp()))":"";}
}
