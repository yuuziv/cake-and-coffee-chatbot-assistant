package vn.doancnpm.ownersecurity;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;
@RestController @RequestMapping("/api/v1/owner/security")
public class OwnerSecurityController {
 private final OwnerSecurityService service;
 private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
 public OwnerSecurityController(OwnerSecurityService service){this.service=service;}
 private ResponseEntity<?> ok(Object response){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(response);}
 private Map<String,String> body(byte[] bytes,HttpServletRequest r,String...keys){try{var type=MediaType.parseMediaType(r.getContentType());if(!type.getType().equals("application")||!type.getSubtype().equals("json")||type.getCharset()!=null&&!type.getCharset().equals(java.nio.charset.StandardCharsets.UTF_8)||bytes.length>65536)throw new IllegalArgumentException();var decoder=java.nio.charset.StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT);var n=JSON.readTree(decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString());if(n==null||!n.isObject()||n.size()!=keys.length)throw new IllegalArgumentException();var map=new HashMap<String,String>();for(String key:keys){if(n.get(key)==null||!n.get(key).isString())throw new IllegalArgumentException();map.put(key,n.get(key).asString());}return map;}catch(RuntimeException|java.nio.charset.CharacterCodingException e){throw new OwnerSecurityProblem(400,"OWNER_INVALID_REQUEST");}}
 private UUID id(String s){try{return UUID.fromString(s);}catch(RuntimeException e){throw new OwnerSecurityProblem(400,"OWNER_INVALID_REQUEST");}}
 @GetMapping("/status") public ResponseEntity<?> status(Authentication a){return ok(service.status(a));}
 @PostMapping("/email/enroll/request") public ResponseEntity<?> enroll(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","email","password");return ok(service.request(a,"ENROLL",b.get("expectedVersion"),b.get("email"),b.get("password"),r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/email/enroll/confirm") public ResponseEntity<?> enrollConfirm(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","challengeId","otp","newPassword");return ok(service.confirm(a,"ENROLL","EMAIL",id(b.get("challengeId")),b.get("expectedVersion"),b.get("otp"),b.get("newPassword"),r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/email/change/request") public ResponseEntity<?> change(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","email","password");return ok(service.request(a,"CHANGE",b.get("expectedVersion"),b.get("email"),b.get("password"),r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/email/change/verify-current") public ResponseEntity<?> current(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","challengeId","otp");return ok(service.confirm(a,"CHANGE","CURRENT",id(b.get("challengeId")),b.get("expectedVersion"),b.get("otp"),null,r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/email/change/verify-new") public ResponseEntity<?> target(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","challengeId","otp");return ok(service.confirm(a,"CHANGE","NEW",id(b.get("challengeId")),b.get("expectedVersion"),b.get("otp"),null,r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/email/change/cancel") public ResponseEntity<?> cancel(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion");return ok(service.cancel(a,b.get("expectedVersion")));}
 @PostMapping("/recovery-codes/request") public ResponseEntity<?> codes(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","password");return ok(service.request(a,"CODES",b.get("expectedVersion"),null,b.get("password"),r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/recovery-codes/confirm") public ResponseEntity<?> codesConfirm(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","challengeId","otp");return ok(service.confirm(a,"CODES","EMAIL",id(b.get("challengeId")),b.get("expectedVersion"),b.get("otp"),null,r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/recovery/request") public ResponseEntity<?> recover(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"email","recoveryCode");return ok(service.recover(a,null,b.get("email"),b.get("recoveryCode"),r.getSession().getId(),r.getRemoteAddr()));}
 @GetMapping("/recovery/status") public ResponseEntity<?> recoveryStatus(Authentication a,HttpServletRequest r){return ok(service.recoveryStatus(a,r.getSession().getId()));}
 @PostMapping("/recovery/resend") public ResponseEntity<?> resend(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion");return ok(service.recoveryResend(a,b.get("expectedVersion"),r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/recovery/confirm") public ResponseEntity<?> recovered(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","challengeId","otp","newPassword");return ok(service.confirm(a,"RECOVER","EMAIL",id(b.get("challengeId")),b.get("expectedVersion"),b.get("otp"),b.get("newPassword"),r.getSession().getId(),r.getRemoteAddr()));}
 @PostMapping("/notifications/retry") public ResponseEntity<?> retry(Authentication a,@RequestBody byte[] bytes,HttpServletRequest r){var b=body(bytes,r,"expectedVersion","password");return ok(service.retryNotices(a,b.get("expectedVersion"),b.get("password"),r.getRemoteAddr()));}
 @RestControllerAdvice(assignableTypes=OwnerSecurityController.class)
 static class Errors {
  private ResponseEntity<?> error(int s,String c){return ResponseEntity.status(s).cacheControl(CacheControl.noStore()).body(Map.of("code",c));}
  @ExceptionHandler(OwnerSecurityProblem.class) ResponseEntity<?> problem(OwnerSecurityProblem e){return error(e.status,e.code);}
  @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class) ResponseEntity<?> forbidden(){return error(403,"OWNER_FORBIDDEN");}
  @ExceptionHandler(vn.doancnpm.identity.application.IdentityProblem.class) ResponseEntity<?> identity(vn.doancnpm.identity.application.IdentityProblem e){return error(e.code()==vn.doancnpm.identity.application.IdentityProblem.Code.PASSWORD_TOO_LARGE?413:400,e.code().name());}
  @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class) ResponseEntity<?> conflict(){return error(409,"OWNER_CONFLICT");}
  @ExceptionHandler({org.springframework.dao.PessimisticLockingFailureException.class,org.springframework.transaction.TransactionException.class}) ResponseEntity<?> retry(){return error(503,"OWNER_RETRY_REQUIRED");}
  @ExceptionHandler(Exception.class) ResponseEntity<?> other(Exception e){org.slf4j.LoggerFactory.getLogger(Errors.class).warn("Owner security failure type={}",e.getClass().getSimpleName());return error(500,"OWNER_INTERNAL_ERROR");}
 }
}
