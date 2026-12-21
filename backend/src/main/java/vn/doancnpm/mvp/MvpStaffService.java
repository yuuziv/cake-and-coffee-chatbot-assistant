package vn.doancnpm.mvp;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;

@Service
public class MvpStaffService {
 private final MvpAuthority a;
 static final Map<String,String> CAPS=Map.of("can_stock_read","INVENTORY_MANAGE","can_stock_write","INVENTORY_MANAGE","can_accept","ORDER_CONFIRM","can_decline","ORDER_CONFIRM","can_cash","ORDER_CONFIRM","can_manage_queue","ORDER_CONFIRM","can_prepare","PRODUCTION_ASSIGNED_UPDATE","can_handover","PICKUP_HANDOVER","can_deliver","DELIVERY_ASSIGNED_UPDATE");
 public MvpStaffService(MvpAuthority a){this.a=a;}
 private MvpAuthority.Access access(Authentication auth,Collection<UUID> targets){return a.management(auth,targets);}
 private Map<String,Object> member(UUID store,UUID id){
  var m=a.one("SELECT m.*,u.display_name,u.status account_status,u.email_verified_at FROM order_request_staff_memberships m JOIN users u ON u.id=m.user_id WHERE m.store_id=? AND m.user_id=?",store,id);var result=MvpAuthority.view(m);
  result.put("effectiveCapabilities",CAPS.entrySet().stream().filter(e->Boolean.TRUE.equals(m.get("active"))&&"ACTIVE".equals(m.get("account_status"))&&m.get("email_verified_at")!=null&&Boolean.TRUE.equals(m.get(e.getKey()))&&a.identity.normalPermission(id,e.getValue())).map(Map.Entry::getKey).sorted().toList());
  result.put("defaultPermissions",a.db.queryForList("SELECT DISTINCT p.code FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=? ORDER BY p.code",String.class,id));
  result.put("ownerReportingAllowed",a.business.owner(id,store));
  result.put("roles",a.db.queryForList("SELECT r.code FROM roles r JOIN user_roles ur ON ur.role_id=r.id WHERE ur.user_id=? ORDER BY r.code",String.class,id));
  result.put("individualGrants",a.db.queryForList("SELECT capability,active,protected,valid_until::text valid_until,version::text version,issuer_id FROM store_job_grants WHERE store_id=? AND user_id=? ORDER BY capability",store,id));
  result.put("protectedIdentity",a.business.protectedIdentity(id));
  var grants=a.db.queryForList("SELECT active,version::text version,array_to_json(ceiling)::text ceiling,valid_until::text valid_until FROM store_manager_grants WHERE store_id=? AND user_id=?",store,id);if(!grants.isEmpty()){var grant=grants.getFirst();grant.put("ceiling",a.json.decode((String)grant.get("ceiling"),List.class));result.put("managerAuthority",grant);}else result.put("managerAuthority",null);
  result.put("owner",a.business.owner(id,store));result.put("manager",a.business.manager(id,store));
  result.put("activeAssignments",a.db.queryForList("SELECT id,state,version::text version FROM mvp_orders WHERE store_id=? AND (assigned_to=? OR delivery_assigned_to=?) AND state IN('READY_TO_PREPARE','IN_PREPARATION','READY_FOR_PICKUP','READY_FOR_DELIVERY','OUT_FOR_DELIVERY') ORDER BY created_at,id LIMIT 100",store,id,id));return result;
 }
 @Transactional public Map<String,Object> list(Authentication auth,int page,int size){MvpAuthority.page(page,size);var scope=access(auth,Set.of());var rows=a.db.queryForList("SELECT user_id FROM order_request_staff_memberships WHERE store_id=? ORDER BY user_id LIMIT ? OFFSET ?",scope.store(),size,(long)page*size);return Map.of("items",rows.stream().map(r->member(scope.store(),(UUID)r.get("user_id"))).toList(),"page",page,"size",size,"totalElements",a.db.queryForObject("SELECT count(*) FROM order_request_staff_memberships WHERE store_id=?",Long.class,scope.store()));}
 @Transactional public Map<String,Object> detail(Authentication auth,UUID id){return member(access(auth,Set.of(id)).store(),id);}
 @Transactional public List<Map<String,Object>> history(Authentication auth,UUID id,int page,int size){MvpAuthority.page(page,size);var scope=access(auth,Set.of(id));member(scope.store(),id);return a.db.queryForList("SELECT id,actor_id,version,active,capabilities,reason,created_at FROM mvp_membership_events WHERE store_id=? AND user_id=? ORDER BY version DESC LIMIT ? OFFSET ?",scope.store(),id,size,(long)page*size).stream().map(r->{var v=MvpAuthority.view(r);v.put("capabilities",a.json.decode(r.get("capabilities").toString(),Map.class));return v;}).toList();}
 @Transactional public Map<String,Object> save(Authentication auth,UUID id,String key,boolean create,String expected,boolean active,Map<String,Boolean> caps,String reason){
  var scope=access(auth,Set.of(id));reason=MvpAuthority.text(reason,240);a.business.target(scope.actor(),scope.store(),id);if(!caps.keySet().equals(CAPS.keySet()))throw new AccessDeniedException("Cannot self-administer or delegate administrative authority");
  var input=Map.of("user",id,"create",create,"version",expected,"active",active,"capabilities",caps,"reason",reason);String op=create?"STAFF_ENROLL":"STAFF_UPDATE";if(a.replay(scope,key,op,input)!=null)return member(scope.store(),id);
  a.one("SELECT id FROM users WHERE id=?",id);
  var old=a.db.queryForList("SELECT * FROM order_request_staff_memberships WHERE user_id=? FOR UPDATE",id);
  if(create&&!old.isEmpty()||!create&&old.isEmpty())throw new MvpProblem(409,"MVP_STALE");
  if(create){if(MvpAuthority.version(expected)!=0)throw MvpProblem.invalid();}else{var m=old.getFirst();if(!scope.store().equals(m.get("store_id")))throw new MvpProblem(404,"MVP_NOT_FOUND");MvpAuthority.expected(m,expected);}
  if(active&&!a.db.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND status='ACTIVE' AND email_verified_at IS NOT NULL)",Boolean.class,id))throw new MvpProblem(422,"MVP_STAFF_NOT_ELIGIBLE");
  var previous=new TreeMap<String,Boolean>();for(String c:CAPS.keySet())previous.put(c,!create&&Boolean.TRUE.equals(old.getFirst().get(c)));
  var effectiveBefore=new TreeMap<>(previous);if(!create&&!Boolean.TRUE.equals(old.getFirst().get("active")))effectiveBefore.replaceAll((k,v)->false);
  a.business.capabilities(scope.actor(),scope.store(),id,effectiveBefore,caps,!active);
  if(create)a.db.update("INSERT INTO order_request_staff_memberships(user_id,store_id,active,assignment_note) VALUES (?,?,?,?)",id,scope.store(),active,reason);
  var args=new ArrayList<Object>();args.add(active);args.add(reason);var columns=new ArrayList<String>();for(var cap:new TreeSet<>(CAPS.keySet())){columns.add(cap+"=?");args.add(caps.get(cap));}args.add(id);
  a.db.update("UPDATE order_request_staff_memberships SET active=?,assignment_note=?,"+String.join(",",columns)+" WHERE user_id=?",args.toArray());
  for(String cap:CAPS.keySet()){
   boolean enabled=active&&caps.get(cap);if(Objects.equals(previous.get(cap),caps.get(cap))&&active&&!create)continue;
   a.db.update("INSERT INTO store_job_grants(store_id,user_id,capability,issuer_id,active,protected,valid_until) VALUES (?,?,?,?,?,?,coalesce((SELECT valid_until FROM store_manager_grants WHERE store_id=? AND user_id=? AND active),'infinity'::timestamptz)) ON CONFLICT(store_id,user_id,capability) DO UPDATE SET issuer_id=excluded.issuer_id,active=excluded.active,protected=excluded.protected OR store_job_grants.protected,valid_until=excluded.valid_until,version=store_job_grants.version+1",scope.store(),id,cap,scope.actor(),enabled,enabled&&a.business.owner(scope.actor(),scope.store()),scope.store(),scope.actor());
  }
  long rev=a.db.queryForObject("SELECT version FROM order_request_staff_memberships WHERE user_id=?",Long.class,id);
  UUID event=UUID.randomUUID();a.db.update("INSERT INTO mvp_membership_events(id,store_id,user_id,actor_id,version,active,capabilities,reason) VALUES (?,?,?,?,?,?,?::jsonb,?)",event,scope.store(),id,scope.actor(),rev,active,a.json.json(caps),reason);
  a.receipt(scope,key,op,input,id);a.audit.record(scope.actor(),"MVP_STAFF_CHANGED","MVP_MEMBERSHIP",id,reason);return member(scope.store(),id);
 }
}
