package vn.doancnpm.operations;
import org.springframework.context.annotation.*;
import vn.doancnpm.payment.domain.PaymentProblem;
@Configuration
public class UnactivatedOperationsConfiguration {
    @Bean public OperationsPolicy unconfiguredOperationsPolicy(){return new OperationsPolicy(){
        public Settings require(){throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);}
        public String mac(String domain,String body){throw new PaymentProblem(PaymentProblem.Code.CONFIGURATION_UNAVAILABLE);}
    };}
}
