package vn.doancnpm.operations;
import java.util.UUID;
import vn.doancnpm.payment.domain.PaymentProblem;
/** Shared derived proof index; authoritative source facts remain the work/delivery roots. */
final class PhysicalUse {
    private PhysicalUse(){}
    static void requireFree(OperationsStore store,UUID employee,UUID ownTask){
        if(Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT to_regclass(current_schema()||'.physical_staff_uses') IS NOT NULL",Boolean.class))&&Boolean.TRUE.equals(store.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM physical_staff_uses WHERE employee_id=? AND closed_at IS NULL AND (?::uuid IS NULL OR work_task IS DISTINCT FROM ?))",Boolean.class,employee,ownTask,ownTask)))throw new PaymentProblem(PaymentProblem.Code.NOT_PAYABLE);
    }
}
