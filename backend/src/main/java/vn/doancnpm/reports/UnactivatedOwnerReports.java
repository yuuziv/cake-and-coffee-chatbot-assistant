package vn.doancnpm.reports;
import org.springframework.context.annotation.*;
import vn.doancnpm.payment.domain.PaymentProblem;
@Configuration
public class UnactivatedOwnerReports {
    @Bean OwnerReportPolicy unconfiguredOwnerReportPolicy(){return ()->{throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);};}
}
