package vn.doancnpm.identity.api;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.*;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.security.*;

@RestControllerAdvice(basePackages = "vn.doancnpm.identity.api")
public class IdentityErrorHandler {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(IdentityErrorHandler.class);
    public record Error(String code) {}
    private final AuditWriter audit;
    private final LoginRateLimiter limiter;
    public IdentityErrorHandler(AuditWriter audit, LoginRateLimiter limiter) { this.audit = audit; this.limiter = limiter; }
    @ExceptionHandler(IdentityProblem.class) ResponseEntity<Error> problem(IdentityProblem failure) {
        int status = switch (failure.code()) {
            case INVALID_REQUEST, INVALID_TOKEN -> 400;
            case NOT_FOUND -> 404;
            case CONFLICT -> 409;
            case ROLE_APPROVAL_REQUIRED -> 403;
            case DELIVERY_UNAVAILABLE -> 503;
            case RATE_LIMITED -> 429;
            case PASSWORD_TOO_LARGE -> 413;
        };
        var builder = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (status == 429) builder.header("Retry-After", Long.toString(limiter.retryAfterSeconds()));
        return builder.body(new Error(failure.code().name()));
    }
    @ExceptionHandler(AuthenticationException.class) ResponseEntity<Error> authentication() { return error(401, "INVALID_CREDENTIALS"); }
    @ExceptionHandler(AccessDeniedException.class) ResponseEntity<Error> denied() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var id = auth != null && auth.getPrincipal() instanceof IdentityPrincipal p ? p.id() : null;
        audit.security(id, "AUTHORIZATION_DENIED", "DENIED");
        return error(403, "FORBIDDEN");
    }
    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class, HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class, HandlerMethodValidationException.class})
    ResponseEntity<Error> invalidInput() { return error(400, "INVALID_REQUEST"); }
    @ExceptionHandler({DataIntegrityViolationException.class, OptimisticLockingFailureException.class, PessimisticLockingFailureException.class})
    ResponseEntity<Error> conflict(RuntimeException failure) {
        Throwable cause = failure;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        LOG.warn("Identity mutation conflict: type={}, sqlState={}", failure.getClass().getSimpleName(),
            cause instanceof java.sql.SQLException sql ? sql.getSQLState() : "none");
        return error(409, "CONFLICT");
    }
    @ExceptionHandler(Exception.class) ResponseEntity<Error> unexpected(Exception failure) {
        // Do not reflect/log exception messages: DB/parser/adapter errors may contain credential input.
        LOG.error("Identity request failed: type={}", failure.getClass().getSimpleName());
        return error(500, "INTERNAL_ERROR");
    }
    private ResponseEntity<Error> error(int status, String code) { return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new Error(code)); }
}
