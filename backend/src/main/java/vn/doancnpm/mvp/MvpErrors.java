package vn.doancnpm.mvp;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.dao.*;
@RestControllerAdvice(basePackages="vn.doancnpm.mvp")
public class MvpErrors {
 private final vn.doancnpm.identity.application.AuditWriter audit;
 public MvpErrors(vn.doancnpm.identity.application.AuditWriter audit){this.audit=audit;}
 private boolean producerDenied(Throwable error){
  var cause=org.springframework.core.NestedExceptionUtils.getMostSpecificCause(error);
  return cause instanceof java.sql.SQLException sql && "P4701".equals(sql.getSQLState());
 }
 private ResponseEntity<?> reply(int s,String code){return ResponseEntity.status(s).cacheControl(CacheControl.noStore()).body(java.util.Map.of("code",code));}
 @ExceptionHandler(vn.doancnpm.orderrequest.OrderRequestProblem.class) ResponseEntity<?> checkout(vn.doancnpm.orderrequest.OrderRequestProblem e){return reply(e.status(),e.code());}
 @ExceptionHandler(vn.doancnpm.identity.application.IdentityProblem.class) ResponseEntity<?> identity(vn.doancnpm.identity.application.IdentityProblem e){int status=switch(e.code()){case DELIVERY_UNAVAILABLE->503;case RATE_LIMITED->429;case CONFLICT->409;case NOT_FOUND->404;case ROLE_APPROVAL_REQUIRED->403;case PASSWORD_TOO_LARGE->413;default->400;};return reply(status,e.code().name());}
 @ExceptionHandler(MvpProblem.class) ResponseEntity<?> error(MvpProblem e){return reply(e.status(),e.code());}
 @ExceptionHandler(AccessDeniedException.class) ResponseEntity<?> denied(){var a=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();var id=a!=null&&a.getPrincipal() instanceof vn.doancnpm.identity.security.IdentityPrincipal p?p.id():null;audit.security(id,"AUTHORIZATION_DENIED","DENIED");return reply(403,"FORBIDDEN");}
 @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class) ResponseEntity<?> media(){return reply(415,"UNSUPPORTED_MEDIA_TYPE");}
 @ExceptionHandler({IllegalArgumentException.class,org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,org.springframework.http.converter.HttpMessageNotReadableException.class,org.springframework.web.bind.MissingServletRequestParameterException.class}) ResponseEntity<?> invalid(Exception error,jakarta.servlet.http.HttpServletRequest request){
  // Spring may reject a wildcard request media type before the controller sees its byte body.
  if(request.getContentType()!=null){try{var t=MediaType.parseMediaType(request.getContentType());if(!t.getType().equals("application")||!t.getSubtype().equals("json")||t.getCharset()!=null&&!t.getCharset().equals(java.nio.charset.StandardCharsets.UTF_8))return reply(415,"UNSUPPORTED_MEDIA_TYPE");}catch(IllegalArgumentException malformed){return reply(415,"UNSUPPORTED_MEDIA_TYPE");}}
  return reply(400,"MVP_INVALID_REQUEST");
 }
 @ExceptionHandler(vn.doancnpm.catalog.application.CatalogProblem.class) ResponseEntity<?> catalog(){return reply(422,"MVP_CATALOG_UNAVAILABLE");}
 @ExceptionHandler(vn.doancnpm.cart.domain.CartProblem.class) ResponseEntity<?> cart(vn.doancnpm.cart.domain.CartProblem e){return reply(e.status(),e.code());}
 @ExceptionHandler(DataIntegrityViolationException.class) ResponseEntity<?> conflict(DataIntegrityViolationException e){return producerDenied(e)?denied():reply(409,"MVP_CONFLICT");}
 @ExceptionHandler({PessimisticLockingFailureException.class,org.springframework.transaction.TransactionException.class}) ResponseEntity<?> busy(Exception e){return producerDenied(e)?denied():reply(503,"MVP_RETRY_REQUIRED");}
 @ExceptionHandler(Exception.class) ResponseEntity<?> unknown(Exception e){if(producerDenied(e))return denied();org.slf4j.LoggerFactory.getLogger(MvpErrors.class).warn("MVP operation failed type={}",e.getClass().getSimpleName());return reply(500,"INTERNAL_ERROR");}
}
