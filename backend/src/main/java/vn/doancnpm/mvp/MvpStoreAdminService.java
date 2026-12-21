package vn.doancnpm.mvp;

import java.util.*;
import java.time.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.domain.TokenPurpose;

@Service
public class MvpStoreAdminService {
 private final MvpAuthority a;private final RecoveryService recovery;
 public MvpStoreAdminService(MvpAuthority a,RecoveryService recovery){this.a=a;this.recovery=recovery;}
 @Transactional public Map<String,Object> authority(Authentication auth){var s=a.management(auth,Set.of());var rows=a.db.queryForList("SELECT user_id,active,array_to_json(ceiling)::text ceiling,version::text version,valid_until::text valid_until FROM store_manager_grants WHERE store_id=? AND user_id=?",s.store(),s.actor());for(var row:rows)row.put("ceiling",a.json.decode((String)row.get("ceiling"),List.class));return Map.of("storeId",s.store(),"owner",a.business.owner(s.actor(),s.store()),"manager",a.business.manager(s.actor(),s.store()),"grantableCapabilities",a.business.ceiling(s.actor(),s.store()),"managerGrant",rows);}
 @Transactional public Map<String,Object> manager(Authentication auth,UUID target,String key,String version,boolean active,List<String> ceiling,String until,String reason){
  var subjects=new HashSet<UUID>(a.db.queryForList("SELECT DISTINCT user_id FROM store_job_grants WHERE issuer_id=? AND active",UUID.class,target));subjects.add(target);var s=a.management(auth,subjects);a.business.requireOwner(s.actor(),s.store());if(!subjects.containsAll(a.db.queryForList("SELECT DISTINCT user_id FROM store_job_grants WHERE issuer_id=? AND active",UUID.class,target)))throw new MvpProblem(409,"MVP_AUTHORITY_CHANGED_RETRY");if(a.business.owner(target,s.store())||target.equals(s.actor()))throw new AccessDeniedException("Owner binding immutable");
  reason=MvpAuthority.text(reason,240);if(!MvpStaffService.CAPS.keySet().containsAll(ceiling)||new HashSet<>(ceiling).size()!=ceiling.size())throw MvpProblem.invalid();
  Instant expiry;try{expiry=Instant.parse(until);int year=expiry.atOffset(ZoneOffset.UTC).getYear();if(year<1||year>9999)throw MvpProblem.invalid();}catch(RuntimeException e){throw MvpProblem.invalid();}if(active&&!expiry.isAfter(a.db.queryForObject("SELECT clock_timestamp()",java.sql.Timestamp.class).toInstant()))throw MvpProblem.invalid();
  var input=Map.of("target",target,"version",version,"active",active,"ceiling",ceiling.stream().sorted().toList(),"until",until,"reason",reason);
  if(a.replay(s,key,"MANAGER_AUTHORITY",input)!=null)return managerView(s.store(),target);
  if(active&&a.db.queryForList("SELECT u.id FROM users u JOIN order_request_staff_memberships m ON m.user_id=u.id AND m.store_id=? AND m.active WHERE u.id=? AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL",s.store(),target).size()!=1)throw new MvpProblem(422,"MVP_STAFF_NOT_ELIGIBLE");
  var old=a.db.queryForList("SELECT * FROM store_manager_grants WHERE store_id=? AND user_id=? FOR UPDATE",s.store(),target);long expected=MvpAuthority.version(version);
  if(old.isEmpty()){if(expected!=0||!active)throw new MvpProblem(409,"MVP_STALE");a.db.update("INSERT INTO store_manager_grants(store_id,user_id,owner_id,active,ceiling,valid_until,version,reason) VALUES (?,?,?,?,?::text[],?,1,?)",s.store(),target,s.actor(),active,"{"+String.join(",",ceiling)+"}",java.sql.Timestamp.from(expiry),reason);}
  else{MvpAuthority.expected(old.getFirst(),version);a.db.update("UPDATE store_manager_grants SET active=?,ceiling=?::text[],valid_until=?,version=version+1,reason=?,updated_at=clock_timestamp() WHERE store_id=? AND user_id=?",active,"{"+String.join(",",ceiling)+"}",java.sql.Timestamp.from(expiry),reason,s.store(),target);}
  long rev=a.db.queryForObject("SELECT version FROM store_manager_grants WHERE store_id=? AND user_id=?",Long.class,s.store(),target);
  event(s,target,"MANAGER_AUTHORITY",rev,reason,input);a.receipt(s,key,"MANAGER_AUTHORITY",input,target);return managerView(s.store(),target);
 }
 private Map<String,Object> managerView(UUID store,UUID target){var result=MvpAuthority.view(a.one("SELECT user_id,active,array_to_json(ceiling)::text ceiling,valid_until::text valid_until,version,owner_id FROM store_manager_grants WHERE store_id=? AND user_id=?",store,target));result.put("ceiling",a.json.decode((String)result.get("ceiling"),List.class));return result;}
 @Transactional public List<Map<String,Object>> history(Authentication auth,UUID id,int page,int size){MvpAuthority.page(page,size);var s=a.management(auth,Set.of(id));a.one("SELECT user_id FROM order_request_staff_memberships WHERE store_id=? AND user_id=?",s.store(),id);return a.db.queryForList("SELECT id,actor_id,subject_id,kind,version,reason,details::text details,created_at FROM store_authority_events WHERE store_id=? AND subject_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",s.store(),id,size,(long)page*size).stream().map(row->{var result=MvpAuthority.view(row);result.put("details",a.json.decode((String)result.get("details"),Map.class));return result;}).toList();}
 @Transactional public Map<String,Object> reset(Authentication auth,UUID target,String key,String version,String reason){var s=a.management(auth,Set.of(target));a.business.target(s.actor(),s.store(),target);if(a.business.technicalIdentity(target))throw new AccessDeniedException("Technical identity reset is not a store-management authority");reason=MvpAuthority.text(reason,240);var m=a.one("SELECT version FROM order_request_staff_memberships WHERE store_id=? AND user_id=? AND active",s.store(),target);MvpAuthority.expected(m,version);var u=a.one("SELECT email,status,email_verified_at FROM users WHERE id=?",target);if(!"ACTIVE".equals(u.get("status"))||u.get("email_verified_at")==null)throw new MvpProblem(422,"MVP_STAFF_NOT_ELIGIBLE");var input=Map.of("target",target,"version",version,"reason",reason);if(a.replay(s,key,"STAFF_RESET",input)==null){
   recovery.request((String)u.get("email"),TokenPurpose.PASSWORD_RESET,"store-staff-reset:"+s.actor());
   event(s,target,"STAFF_RESET",MvpAuthority.version(version),reason,Map.of("delivery","REQUESTED"));a.receipt(s,key,"STAFF_RESET",input,target);
  }return Map.of("status","RESET_REQUESTED");}
 private void event(MvpAuthority.Access s,UUID target,String kind,long version,String reason,Object details){a.db.update("INSERT INTO store_authority_events(id,store_id,actor_id,subject_id,kind,version,reason,details) VALUES (?,?,?,?,?,?,?,?::jsonb)",UUID.randomUUID(),s.store(),s.actor(),target,kind,version,reason,a.json.json(details));a.audit.record(s.actor(),"MVP_STAFF_CHANGED","MVP_MEMBERSHIP",target,reason);}
}
