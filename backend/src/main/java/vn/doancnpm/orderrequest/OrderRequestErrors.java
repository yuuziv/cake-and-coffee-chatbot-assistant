package vn.doancnpm.orderrequest;

import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import vn.doancnpm.cart.domain.CartProblem;
import vn.doancnpm.catalog.application.CatalogProblem;

@RestControllerAdvice(basePackageClasses=OrderRequestController.class)
public class OrderRequestErrors {
    private final vn.doancnpm.identity.application.AuditWriter audit;
    public OrderRequestErrors(vn.doancnpm.identity.application.AuditWriter audit){this.audit=audit;}
    public record Error(String code) {}
    @ExceptionHandler(OrderRequestProblem.class) ResponseEntity<Error> request(OrderRequestProblem e){return error(e.status(),e.code());}
    @ExceptionHandler(CartProblem.class) ResponseEntity<Error> cart(CartProblem e){return error(e.status(),e.code());}
    @ExceptionHandler(CatalogProblem.class) ResponseEntity<Error> catalog(CatalogProblem e){
        return error(e.code()==CatalogProblem.Code.NOT_FOUND?404:e.code()==CatalogProblem.Code.NOT_SELLABLE?409:400,e.code().name());
    }
    @ExceptionHandler(AccessDeniedException.class) ResponseEntity<Error> denied(){
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        var id=auth!=null&&auth.getPrincipal() instanceof vn.doancnpm.identity.security.IdentityPrincipal p?p.id():null;
        audit.security(id,"AUTHORIZATION_DENIED","DENIED");return error(403,"FORBIDDEN");
    }
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class) ResponseEntity<Error> media(){return error(415,"UNSUPPORTED_MEDIA_TYPE");}
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<Error> invalid(){return error(400,"INVALID_REQUEST");}
    @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<Error> conflict(){return error(409,"CONFLICT");}
    @ExceptionHandler(PessimisticLockingFailureException.class) ResponseEntity<Error> busy(){return error(503,"REQUEST_RETRY_REQUIRED");}
    @ExceptionHandler(Exception.class) ResponseEntity<Error> unexpected(Exception e){
        org.slf4j.LoggerFactory.getLogger(OrderRequestErrors.class).error("Order request failed: type={}",e.getClass().getSimpleName());
        return error(500,"INTERNAL_ERROR");
    }
    private static ResponseEntity<Error> error(int status,String code){return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Error(code));}
}
