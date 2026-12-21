package vn.doancnpm.catalog.api;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.*;
import vn.doancnpm.catalog.application.CatalogProblem;
import vn.doancnpm.identity.application.AuditWriter;
import vn.doancnpm.identity.security.IdentityPrincipal;

@RestControllerAdvice(basePackages="vn.doancnpm.catalog.api")
public class CatalogErrorHandler {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(CatalogErrorHandler.class);
    public record Error(String code) {}
    private final AuditWriter audit;
    public CatalogErrorHandler(AuditWriter audit) {this.audit=audit;}
    @ExceptionHandler(CatalogProblem.class) ResponseEntity<Error> problem(CatalogProblem failure) {
        int status=switch(failure.code()) {case NOT_FOUND->404;case CONFLICT,NOT_SELLABLE,IMMUTABLE_RECIPE->409;default->400;};
        return error(status,failure.code().name());
    }
    @ExceptionHandler(AccessDeniedException.class) ResponseEntity<Error> denied() {
        var auth=SecurityContextHolder.getContext().getAuthentication();var id=auth!=null&&auth.getPrincipal() instanceof IdentityPrincipal p?p.id():null;
        audit.security(id,"AUTHORIZATION_DENIED","DENIED");return error(403,"FORBIDDEN");
    }
    @ExceptionHandler({MethodArgumentNotValidException.class,ConstraintViolationException.class,HttpMessageNotReadableException.class,MethodArgumentTypeMismatchException.class,HandlerMethodValidationException.class})
    ResponseEntity<Error> invalid() {return error(400,"INVALID_REQUEST");}
    @ExceptionHandler({DataIntegrityViolationException.class,OptimisticLockingFailureException.class,PessimisticLockingFailureException.class})
    ResponseEntity<Error> conflict() {return error(409,"CONFLICT");}
    @ExceptionHandler(Exception.class) ResponseEntity<Error> unexpected(Exception failure) {LOG.error("Catalog request failed: type={}",failure.getClass().getSimpleName());return error(500,"INTERNAL_ERROR");}
    private ResponseEntity<Error> error(int status,String code) {return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Error(code));}
}
