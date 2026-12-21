package vn.doancnpm.operations;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import vn.doancnpm.payment.domain.PaymentProblem;
/** Server DB time only. No runtime clock override, accelerated profile or caller timestamp. */
@Component
public class WorkStartGate {
    private final JdbcTemplate jdbc;
    public WorkStartGate(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public static class NotDue extends PaymentProblem {public NotDue(){super(PaymentProblem.Code.NOT_PAYABLE);}}
    public void requireDue(Instant from,Instant until){
        Instant now=jdbc.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant();
        if(now.isBefore(from)||!now.isBefore(until))throw new NotDue();
    }
}
