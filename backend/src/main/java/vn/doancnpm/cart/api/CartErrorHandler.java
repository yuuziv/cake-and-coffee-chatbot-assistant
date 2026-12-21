package vn.doancnpm.cart.api;

import org.springframework.web.bind.annotation.*;
import org.springframework.http.*;
import org.springframework.dao.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.security.access.AccessDeniedException;
import vn.doancnpm.cart.domain.CartProblem;
import vn.doancnpm.catalog.application.CatalogProblem;

@RestControllerAdvice(basePackages="vn.doancnpm.cart.api")
public class CartErrorHandler {
    private final vn.doancnpm.identity.application.AuditWriter audit;
    public CartErrorHandler(vn.doancnpm.identity.application.AuditWriter audit) {this.audit=audit;}
    public record Error(String code) {}
    @ExceptionHandler(CartProblem.class) ResponseEntity<Error> cart(CartProblem e) {return error(e.status(),e.code());}
    @ExceptionHandler(CatalogProblem.class) ResponseEntity<Error> catalog(CatalogProblem e) {
        return error(e.code()==CatalogProblem.Code.NOT_FOUND?404:e.code()==CatalogProblem.Code.NOT_SELLABLE?409:400,e.code().name());
    }
    @ExceptionHandler(AccessDeniedException.class) ResponseEntity<Error> denied() {
        var auth=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        var actor=auth!=null&&auth.getPrincipal() instanceof vn.doancnpm.identity.security.IdentityPrincipal p?p.id():null;
        audit.security(actor,"AUTHORIZATION_DENIED","DENIED");return error(403,"FORBIDDEN");
    }
    @ExceptionHandler({HttpMessageNotReadableException.class,MethodArgumentNotValidException.class,MethodArgumentTypeMismatchException.class})
    ResponseEntity<Error> invalid() {return error(400,"INVALID_REQUEST");}
    @ExceptionHandler(ArithmeticException.class) ResponseEntity<Error> overflow() {return error(400,"PRICE_OVERFLOW");}
    @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<Error> conflict() {return error(409,"CONFLICT");}
    @ExceptionHandler(PessimisticLockingFailureException.class) ResponseEntity<Error> contention() {return error(503,"CART_RETRY_REQUIRED");}
    @ExceptionHandler(Exception.class) ResponseEntity<Error> unexpected(Exception e) {
        org.slf4j.LoggerFactory.getLogger(CartErrorHandler.class).error("Cart request failed: type={}",e.getClass().getSimpleName());
        return error(500,"INTERNAL_ERROR");
    }
    private ResponseEntity<Error> error(int status,String code) {return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Error(code));}
}
