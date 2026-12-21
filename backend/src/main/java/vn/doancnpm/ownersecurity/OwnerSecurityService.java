package vn.doancnpm.ownersecurity;

import java.util.*;
import java.time.*;
import java.sql.Timestamp;
import java.security.*;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.access.AccessDeniedException;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.domain.EmailAddress;
import vn.doancnpm.identity.security.*;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;
import vn.doancnpm.common.audit.BusinessAudit;
import static vn.doancnpm.identity.application.IdentityMailGateway.OwnerPurpose.*;

/** User -> Owner state -> challenge/code row locks. No web principal can create an Owner binding. */
@Service
@Transactional(noRollbackFor=OwnerSecurityProblem.class)
public class OwnerSecurityService {
 private final JdbcTemplate db;private final IdentityWriteFence identity;private final IdentityMailGateway mail;
 private final PasswordEncoder passwords;private final ObjectProvider<OrderRequestStoreAuthority> stores;
 private final LoginRateLimiter limiter;private final BusinessAudit audit;private final OwnerNoticeSender notices;private final OwnerSecurityPolicy policy;
 private final SecureRandom random=new SecureRandom();
 private record Scope(UUID user,UUID store,Map<String,Object> security,Map<String,Object> account){}
 public OwnerSecurityService(JdbcTemplate db,IdentityWriteFence identity,IdentityMailGateway mail,PasswordEncoder passwords,ObjectProvider<OrderRequestStoreAuthority> stores,LoginRateLimiter limiter,BusinessAudit audit,OwnerNoticeSender notices,OwnerSecurityPolicy policy){this.policy=policy;this.db=db;this.identity=identity;this.mail=mail;this.passwords=passwords;this.stores=stores;this.limiter=limiter;this.audit=audit;this.notices=notices;}
 private OwnerSecurityProblem error(int status,String code){return new OwnerSecurityProblem(status,code);}
 private UUID store(){try{return stores.getIfUnique().requireCurrentStore().storeId();}catch(RuntimeException e){throw error(503,"STORE_CONFIGURATION_UNAVAILABLE");}}
 private UUID boundOwner(UUID store){var rows=db.queryForList("SELECT user_id FROM store_owners WHERE store_id=?",store);if(rows.size()!=1)throw new AccessDeniedException("Independent Owner binding required");return (UUID)rows.getFirst().get("user_id");}
 private Scope scope(Authentication auth,boolean anonymous){if(!policy.installed())throw error(503,"OWNER_SCHEMA_UPGRADE_REQUIRED");UUID shop=store(),user=boundOwner(shop);
  if(auth!=null&&auth.getPrincipal() instanceof IdentityPrincipal p){if(!user.equals(p.id()))throw new AccessDeniedException("Owner identity required");identity.lock(auth,Set.of());}
  else{if(!anonymous)throw new AccessDeniedException("Owner session required");db.execute("SET LOCAL lock_timeout='5s'");db.execute("SET LOCAL statement_timeout='15s'");db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE",user);}
  var u=db.queryForMap("SELECT id,email,password_hash,status,security_epoch,email_verified_at FROM users WHERE id=?",user);
  if(!"ACTIVE".equals(u.get("status"))||!db.queryForObject("SELECT store_has_owner_binding(?,?)",Boolean.class,user,shop))throw new AccessDeniedException("Current independent Owner binding required");
  var sec=db.queryForMap("SELECT * FROM owner_security WHERE user_id=? AND store_id=? FOR UPDATE",user,shop);return new Scope(user,shop,sec,u);
 }
 private long number(Map<String,Object> r,String key){return ((Number)r.get(key)).longValue();}
 private long version(String v){try{if(v==null||!v.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException();return Long.parseLong(v);}catch(RuntimeException e){throw error(400,"OWNER_INVALID_REQUEST");}}
 private void expected(Scope s,String version){if(number(s.security,"version")!=version(version))throw error(409,"OWNER_STALE_VERSION");}
 private void active(Scope s){if(!Boolean.TRUE.equals(s.security.get("bootstrap_ready"))||!"ACTIVE".equals(s.security.get("state"))||!Objects.equals(s.account.get("email"),s.security.get("verified_email")))throw error(403,"OWNER_EMAIL_ENROLLMENT_REQUIRED");}
 private Instant now(){return db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
 private String hash(String input){return LoginRateLimiter.key(input);}
 private boolean equal(String a,String b){return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII),b.getBytes(StandardCharsets.US_ASCII));}
 private String secret(int bytes){byte[] b=new byte[bytes];random.nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
 private String email(String input){String e=EmailAddress.normalize(input);if(e.length()>254||!e.matches("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?\\.[A-Za-z]{2,}"))throw error(400,"OWNER_EMAIL_UNAVAILABLE");return e;}
 private void availableEmail(Scope s,String e){if(db.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE email=? AND id<>?)",Boolean.class,e,s.user))throw error(409,"OWNER_EMAIL_UNAVAILABLE");}
 private void stepUp(Scope s,String password){PasswordPolicy.validate(password);if(!passwords.matches(password,(String)s.account.get("password_hash")))throw error(403,"OWNER_STEP_UP_REQUIRED");}
 private void available(){if(!mail.available())throw error(503,"OWNER_MAIL_UNAVAILABLE");}
 private void rate(String purpose,String identifier,String address,int max){
  if(!limiter.acquire("OWNER_"+purpose,identifier,address))throw error(429,"OWNER_RATE_LIMITED");
  String k=hash(purpose+"|"+identifier);int count=db.queryForObject("INSERT INTO owner_security_rates(key_hash,window_at,attempts) VALUES (?,date_trunc('hour',clock_timestamp()),1) ON CONFLICT(key_hash,window_at) DO UPDATE SET attempts=owner_security_rates.attempts+1 RETURNING attempts",Integer.class,k);if(count>max)throw error(429,"OWNER_RATE_LIMITED");
 }
 private void sendRate(Scope s,String purpose,String recipient,String ip){rate(purpose+"_ACCOUNT",s.user.toString(),ip,5);rate(purpose+"_EMAIL",hash(recipient),ip,5);rate(purpose+"_IP",ip,ip,20);var last=db.queryForList("SELECT created_at FROM owner_security_ops WHERE user_id=? AND kind=? ORDER BY created_at DESC LIMIT 1",s.user,purpose);if(!last.isEmpty()&&((Timestamp)last.getFirst().get("created_at")).toInstant().plusSeconds(60).isAfter(now()))throw error(429,"OWNER_RESEND_COOLDOWN");}
 private Map<String,Object> status(Scope s){var op=s.security.get("active_op");var result=new LinkedHashMap<String,Object>();result.put("state",s.security.get("state"));result.put("code","ACTIVE".equals(s.security.get("state"))?"OWNER_SECURITY_ACTIVE":"OWNER_EMAIL_ENROLLMENT_REQUIRED");result.put("version",number(s.security,"version")+"");result.put("bootstrapReady",s.security.get("bootstrap_ready"));result.put("temporaryPassword",s.security.get("temporary_password"));result.put("operatorRecovery","BLOCKED_INDEPENDENT_AUTHORITY_UNAVAILABLE");result.put("challenge",op==null?null:db.queryForList("SELECT id,kind,phase,status,expires_at,attempts FROM owner_security_ops WHERE id=?",op).stream().map(this::view).findFirst().orElse(null));result.put("notificationStatus",db.queryForList("SELECT status,count(*)::text count FROM owner_security_notices WHERE user_id=? GROUP BY status ORDER BY status",s.user));result.put("hasRecoveryCodes",db.queryForObject("SELECT EXISTS(SELECT 1 FROM owner_recovery_codes WHERE user_id=? AND generation=? AND used_at IS NULL AND expires_at>clock_timestamp())",Boolean.class,s.user,s.security.get("recovery_generation")));return result;}
 private Map<String,Object> view(Map<String,Object> r){var result=new LinkedHashMap<String,Object>();r.forEach((k,v)->result.put(k,v instanceof Timestamp t?t.toInstant().toString():v));return result;}
 public Map<String,Object> status(Authentication auth){return status(scope(auth,false));}
 private void event(Scope s,String kind){audit.record(s.user,"OWNER_SECURITY_CHANGED","OWNER_SECURITY",s.user,kind);}
 private String verifier(Scope s,UUID id,String kind,String phase,long rev,String email,String session,String code){return hash(s.store+"|"+s.user+"|"+id+"|"+kind+"|"+phase+"|"+rev+"|"+number(s.account,"security_epoch")+"|"+email+"|"+hash(session)+"|"+code);}
 private void recoveryWindow(Scope s,Map<String,Object> op){if(!db.queryForObject("SELECT EXISTS(SELECT 1 FROM owner_recovery_codes WHERE id=? AND user_id=? AND used_at>clock_timestamp()-interval '15 minutes' AND expires_at>clock_timestamp())",Boolean.class,op.get("proof_ref"),s.user))throw error(400,"OWNER_RECOVERY_EXPIRED");}
 private IdentityMailGateway.OwnerPurpose purpose(String kind,String phase){return switch(kind){case "ENROLL"->ENROLL;case "CODES"->RECOVERY_CODES;case "RECOVER"->RECOVER;default->phase.equals("CURRENT")?CHANGE_CURRENT:CHANGE_NEW;};}
 private Map<String,Object> issue(Scope s,String kind,String phase,String target,String session,UUID proof){
  var old=s.security.get("active_op");if(old!=null)db.update("UPDATE owner_security_ops SET status='CANCELLED' WHERE id=? AND status IN('SENT','DELIVERY_FAILED')",old);
  UUID id=UUID.randomUUID();long rev=number(s.security,"version")+1;String code=secret(16),recipient=phase.equals("CURRENT")?(String)s.security.get("verified_email"):target;
  db.update("INSERT INTO owner_security_ops(id,user_id,kind,phase,status,target_email,verifier,session_hash,issued_epoch,issued_version,expires_at,proof_ref) VALUES (?,?,?,?,'SENT',?,?,?,?,?,clock_timestamp()+interval '5 minutes',?)",id,s.user,kind,phase,target,verifier(s,id,kind,phase,rev,recipient,session,code),hash(session),number(s.account,"security_epoch"),rev,proof);
  String state=kind.equals("ENROLL")?"PENDING_EMAIL_VERIFICATION":kind.equals("RECOVER")?"RECOVERY_LOCKED":(String)s.security.get("state");
  db.update("UPDATE owner_security SET state=?,version=?,active_op=?,updated_at=clock_timestamp() WHERE user_id=?",state,rev,id,s.user);event(s,kind+"_REQUESTED");
  try{mail.sendOwner(recipient,purpose(kind,phase),code);}catch(RuntimeException failure){db.update("UPDATE owner_security_ops SET status='DELIVERY_FAILED' WHERE id=?",id);throw error(503,"OWNER_MAIL_DELIVERY_FAILED");}
  return Map.of("code","OWNER_OTP_SENT","challengeId",id,"version",Long.toString(rev),"expiresInSeconds",300);
 }
 public Map<String,Object> request(Authentication auth,String kind,String expected,String target,String password,String session,String ip){var s=scope(auth,false);expected(s,expected);available();
  if(kind.equals("ENROLL")){if(!Boolean.TRUE.equals(s.security.get("bootstrap_ready")))throw error(503,"OWNER_OPERATOR_PROVISIONING_REQUIRED");if(!Set.of("PENDING_OWNER_ENROLLMENT","PENDING_EMAIL_VERIFICATION").contains(s.security.get("state")))throw error(409,"OWNER_STATE_CONFLICT");target=email(target);rate("STEP_UP",s.user.toString(),ip,10);stepUp(s,password);availableEmail(s,target);}
  else{active(s);rate("STEP_UP",s.user.toString(),ip,10);stepUp(s,password);if(kind.equals("CHANGE")){target=email(target);availableEmail(s,target);if(target.equals(s.security.get("verified_email")))throw error(400,"OWNER_EMAIL_UNAVAILABLE");}else target=(String)s.security.get("verified_email");}
  sendRate(s,kind,target,ip);return issue(s,kind,kind.equals("CHANGE")?"CURRENT":"EMAIL",target,session,null);
 }
 private Map<String,Object> challenge(Scope s,UUID id,String expected,String session,String kind,String phase,String code,String ip){expected(s,expected);var rows=db.queryForList("SELECT * FROM owner_security_ops WHERE id=? AND user_id=? FOR UPDATE",id,s.user);if(rows.isEmpty()||!id.equals(s.security.get("active_op")))throw error(400,"OWNER_OTP_INVALID");var op=rows.getFirst();
  if(!kind.equals(op.get("kind"))||!phase.equals(op.get("phase"))||!hash(session).equals(op.get("session_hash"))||number(op,"issued_epoch")!=number(s.account,"security_epoch")||number(op,"issued_version")!=number(s.security,"version"))throw error(400,"OWNER_OTP_INVALID");
  if("LOCKED".equals(op.get("status")))throw error(429,"OWNER_OTP_LOCKED");if(kind.equals("RECOVER"))recoveryWindow(s,op);if(!"SENT".equals(op.get("status")))throw error(400,"OWNER_OTP_INVALID");if(!((Timestamp)op.get("expires_at")).toInstant().isAfter(now()))throw error(400,"OWNER_OTP_EXPIRED");
  rate("OTP_CONFIRM_IP",ip,ip,100);String recipient=phase.equals("CURRENT")?(String)s.security.get("verified_email"):(String)op.get("target_email");
  if(code==null||!equal((String)op.get("verifier"),verifier(s,id,kind,phase,number(op,"issued_version"),recipient,session,code))){int attempts=((Number)op.get("attempts")).intValue()+1;db.update("UPDATE owner_security_ops SET attempts=?,status=CASE WHEN ?>=5 THEN 'LOCKED' ELSE status END WHERE id=?",attempts,attempts,id);event(s,"OTP_DENIED");throw error(attempts>=5?429:400,attempts>=5?"OWNER_OTP_LOCKED":"OWNER_OTP_INVALID");}return op;
 }
 public Map<String,Object> confirm(Authentication auth,String kind,String phase,UUID id,String expected,String code,String newPassword,String session,String ip){var s=scope(auth,kind.equals("RECOVER"));var op=challenge(s,id,expected,session,kind,phase,code,ip);
  if(kind.equals("CHANGE")&&phase.equals("CURRENT")){available();String target=(String)op.get("target_email");availableEmail(s,target);sendRate(s,"CHANGE_NEW",target,ip);db.update("UPDATE owner_security_ops SET status='USED' WHERE id=?",id);return issue(s,"CHANGE","NEW",target,session,null);}
  if(kind.equals("CODES")){active(s);UUID generation=UUID.randomUUID();var codes=new ArrayList<String>();db.update("UPDATE owner_recovery_codes SET used_at=coalesce(used_at,clock_timestamp()) WHERE user_id=?",s.user);for(int i=0;i<8;i++){String raw=secret(32);codes.add(raw);db.update("INSERT INTO owner_recovery_codes(id,user_id,generation,verifier,expires_at) VALUES (?,?,?,?,clock_timestamp()+interval '365 days')",UUID.randomUUID(),s.user,generation,hash(s.user+"|"+generation+"|"+raw));}db.update("UPDATE owner_security SET recovery_generation=?,active_op=NULL,version=version+1 WHERE user_id=?",generation,s.user);db.update("UPDATE owner_security_ops SET status='USED' WHERE id=?",id);event(s,"RECOVERY_CODES_ISSUED");return Map.of("code","OWNER_RECOVERY_CODES_ISSUED_ONCE","version",Long.toString(number(s.security,"version")+1),"recoveryCodes",codes);}
  String target=(String)op.get("target_email");availableEmail(s,target);String encoded=(String)s.account.get("password_hash");
  if(Boolean.TRUE.equals(s.security.get("temporary_password"))||kind.equals("RECOVER")){
   try{policy.validateNewPassword(s.user,newPassword);}
   catch(IdentityProblem invalid){throw error(400,"OWNER_INVALID_REQUEST");}
   if(passwords.matches(newPassword,encoded))throw error(400,"OWNER_NEW_PASSWORD_REQUIRED");
   encoded=passwords.encode(newPassword);
  }
  String old=(String)s.account.get("email");db.update("UPDATE users SET email=?,email_verified_at=clock_timestamp(),password_hash=?,security_epoch=security_epoch+1,version=version+1 WHERE id=?",target,encoded,s.user);
  db.update("UPDATE owner_security SET state='ACTIVE',verified_email=?,temporary_password=false,active_op=NULL,version=version+1,updated_at=clock_timestamp() WHERE user_id=?",target,s.user);db.update("UPDATE owner_security_ops SET status='USED' WHERE id=?",id);
  db.update("UPDATE identity_tokens SET consumed_at=coalesce(consumed_at,clock_timestamp()) WHERE user_id=? AND consumed_at IS NULL",s.user);db.update("UPDATE owner_recovery_codes SET used_at=coalesce(used_at,clock_timestamp()) WHERE user_id=?",s.user);
  event(s,kind+"_COMPLETED");if(!kind.equals("ENROLL"))queueNotices(s,id,old,target);return Map.of("code","OWNER_REAUTHENTICATION_REQUIRED","version",Long.toString(number(s.security,"version")+1),"notificationStatus",kind.equals("ENROLL")?"NOT_REQUIRED":"QUEUED");
 }
 public Map<String,Object> cancel(Authentication auth,String expected){var s=scope(auth,false);expected(s,expected);active(s);if(s.security.get("active_op")!=null)db.update("UPDATE owner_security_ops SET status='CANCELLED' WHERE id=? AND user_id=?",s.security.get("active_op"),s.user);db.update("UPDATE owner_security SET active_op=NULL,version=version+1 WHERE user_id=?",s.user);event(s,"CHANGE_CANCELLED");return Map.of("code","OWNER_OPERATION_CANCELLED","version",Long.toString(number(s.security,"version")+1));}
 public Map<String,Object> recover(Authentication auth,String expected,String target,String recoveryCode,String session,String ip){rate("RECOVERY_IP",ip,ip,20);var s=scope(auth,true);if(expected!=null)expected(s,expected);if(!Set.of("ACTIVE","RECOVERY_LOCKED").contains(s.security.get("state")))throw error(400,"OWNER_RECOVERY_INVALID");available();target=email(target);UUID generation=(UUID)s.security.get("recovery_generation");String digest=hash(s.user+"|"+generation+"|"+recoveryCode);var codes=db.queryForList("SELECT * FROM owner_recovery_codes WHERE user_id=? AND generation=? AND used_at IS NULL AND expires_at>clock_timestamp() FOR UPDATE",s.user,generation);Map<String,Object> match=null;for(var c:codes)if(equal((String)c.get("verifier"),digest))match=c;if(match==null)throw error(400,"OWNER_RECOVERY_INVALID");availableEmail(s,target);sendRate(s,"RECOVER",target,ip);db.update("UPDATE owner_recovery_codes SET used_at=clock_timestamp() WHERE id=?",match.get("id"));return issue(s,"RECOVER","EMAIL",target,session,(UUID)match.get("id"));}
 public Map<String,Object> recoveryStatus(Authentication auth,String session){var s=scope(auth,true);var rows=db.queryForList("SELECT id,status,expires_at FROM owner_security_ops WHERE id=? AND user_id=? AND kind='RECOVER' AND session_hash=? AND status IN('SENT','DELIVERY_FAILED')",s.security.get("active_op"),s.user,hash(session));if(rows.size()!=1)throw error(404,"OWNER_RECOVERY_NOT_FOUND");return Map.of("challenge",view(rows.getFirst()),"version",Long.toString(number(s.security,"version")));}
 public Map<String,Object> recoveryResend(Authentication auth,String expected,String session,String ip){var s=scope(auth,true);expected(s,expected);var rows=db.queryForList("SELECT * FROM owner_security_ops WHERE id=? AND user_id=? AND kind='RECOVER' AND session_hash=? AND status IN('SENT','DELIVERY_FAILED')",s.security.get("active_op"),s.user,hash(session));if(rows.size()!=1)throw error(400,"OWNER_RECOVERY_INVALID");var op=rows.getFirst();recoveryWindow(s,op);available();sendRate(s,"RECOVER",(String)op.get("target_email"),ip);return issue(s,"RECOVER","EMAIL",(String)op.get("target_email"),session,(UUID)op.get("proof_ref"));}
 private void queueNotices(Scope s,UUID op,String old,String target){var ids=new ArrayList<UUID>();for(String recipient:new LinkedHashSet<>(List.of(old,target))){UUID id=UUID.randomUUID();db.update("INSERT INTO owner_security_notices(id,user_id,operation_id,recipient) VALUES (?,?,?,?)",id,s.user,op,recipient);ids.add(id);}TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){for(UUID id:ids)try{notices.send(id);}catch(RuntimeException ignored){}}});}
 public Map<String,Object> retryNotices(Authentication auth,String expected,String password,String ip){var s=scope(auth,false);expected(s,expected);active(s);rate("NOTICE_RETRY",s.user.toString(),ip,5);stepUp(s,password);var ids=db.queryForList("SELECT id FROM owner_security_notices WHERE user_id=? AND status<>'SENT' AND attempts<3 ORDER BY created_at LIMIT 10",UUID.class,s.user);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){for(UUID id:ids)try{notices.send(id);}catch(RuntimeException ignored){}}});db.update("UPDATE owner_security SET version=version+1 WHERE user_id=?",s.user);event(s,"NOTICE_RETRY_REQUESTED");return Map.of("code","OWNER_NOTICES_QUEUED","version",Long.toString(number(s.security,"version")+1));}
}
