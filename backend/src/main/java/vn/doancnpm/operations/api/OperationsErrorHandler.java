package vn.doancnpm.operations.api;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import vn.doancnpm.payment.domain.PaymentProblem;
import vn.doancnpm.identity.application.AuditWriter;
import vn.doancnpm.identity.security.IdentityPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
@RestControllerAdvice(basePackages="vn.doancnpm.operations.api")
public class OperationsErrorHandler {
    public record Error(String code) {}
    private final AuditWriter audit;
    public OperationsErrorHandler(AuditWriter audit){this.audit=audit;}
    @ExceptionHandler(vn.doancnpm.operations.WorkStartGate.NotDue.class) ResponseEntity<Error> timing(){return error(409,"OP_WORK_NOT_DUE");}
    @ExceptionHandler(vn.doancnpm.operations.SyntheticDeliveryAdmission.Indeterminate.class) ResponseEntity<Error> indeterminate(){return error(409,"OP_DELIVERY_INDETERMINATE");}
    @ExceptionHandler(vn.doancnpm.operations.SyntheticDeliveryAdmission.OutOfRange.class) ResponseEntity<Error> outside(){return error(409,"OP_DELIVERY_OUT_OF_RANGE");}
    @ExceptionHandler(vn.doancnpm.checkout.domain.CheckoutProblem.class) ResponseEntity<Error> checkout(vn.doancnpm.checkout.domain.CheckoutProblem problem){int status=switch(problem.code()){case INVALID_INPUT->400;case FORBIDDEN->403;case NOT_FOUND->404;case CONFIGURATION_UNAVAILABLE,DATA_UNAVAILABLE,RETRY_REQUIRED->503;case RATE_LIMITED->429;default->409;};return error(status,"OP_CHECKOUT_"+problem.code().name());}
    @ExceptionHandler(PaymentProblem.class) ResponseEntity<Error> problem(PaymentProblem error){
        int status=switch(error.code()){case FORBIDDEN->403;case NOT_FOUND->404;case CONFIGURATION_UNAVAILABLE->503;case REVISION_CONFLICT,IDEMPOTENCY_CONFLICT,NOT_PAYABLE->409;case RETRY_REQUIRED->503;case RATE_LIMITED->429;default->400;};
        if(error.code()==PaymentProblem.Code.FORBIDDEN){var auth=SecurityContextHolder.getContext().getAuthentication();audit.security(auth!=null&&auth.getPrincipal() instanceof IdentityPrincipal p?p.id():null,"AUTHORIZATION_DENIED","DENIED");}
        return error(status,"OP_"+error.code().name());
    }
    @ExceptionHandler({HttpMessageNotReadableException.class,MissingRequestHeaderException.class,MethodArgumentTypeMismatchException.class,org.springframework.web.bind.MissingServletRequestParameterException.class}) ResponseEntity<Error> invalid(){return error(400,"OP_INVALID_REQUEST");}
    private ResponseEntity<Error> error(int status,String code){return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Error(code));}
}
