package vn.doancnpm.mvp;

import java.util.*;
import java.sql.Timestamp;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;

/** Same User -> store/member -> settings lock order as normal cafe operations. No IAM grants. */
@Component
class MvpAuthority {
 final JdbcTemplate db;final IdentityWriteFence identity;final BusinessAudit audit;final CartStore json;
 final vn.doancnpm.identity.application.StoreBusinessAuthority business;
 private final ObjectProvider<OrderRequestStoreAuthority> stores;
 record Access(UUID actor,UUID store,Map<String,Object> member,Map<String,Object> settings){}
 MvpAuthority(JdbcTemplate db,IdentityWriteFence identity,BusinessAudit audit,CartStore json,ObjectProvider<OrderRequestStoreAuthority> stores,vn.doancnpm.identity.application.StoreBusinessAuthority business){this.business=business;this.db=db;this.identity=identity;this.audit=audit;this.json=json;this.stores=stores;}
 Access access(Authentication auth,Collection<UUID> targets,String cap,String permission){
  identity.lock(auth,targets);identity.requireNormalPermission(auth,permission);UUID store;
  try{store=stores.getIfUnique().requireCurrentStore().storeId();}catch(RuntimeException e){throw new MvpProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
  var rows=db.queryForList("SELECT * FROM order_request_staff_memberships WHERE user_id=? AND store_id=? AND active FOR SHARE",identity.actor(auth),store);
  if(rows.size()!=1||Arrays.stream(cap.split("\\|")).noneMatch(c->Boolean.TRUE.equals(rows.getFirst().get(c))))throw new AccessDeniedException("Explicit current store capability required");
  var settings=db.queryForList("SELECT * FROM mvp_store_settings WHERE store_id=? FOR UPDATE",store);
  return new Access(identity.actor(auth),store,rows.getFirst(),settings.isEmpty()?Map.of():settings.getFirst());
 }
 Access management(Authentication auth,Collection<UUID> targets){return administrative(auth,targets,false);}
 Access owner(Authentication auth){return administrative(auth,Set.of(),true);}
 private Access administrative(Authentication auth,Collection<UUID> targets,boolean owner){
  identity.lock(auth,targets);UUID store;
  try{store=stores.getIfUnique().requireCurrentStore().storeId();}catch(RuntimeException e){throw new MvpProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
  UUID actor=identity.actor(auth);if(owner)business.requireOwner(actor,store);else business.manage(actor,store);
  var m=one("SELECT * FROM order_request_staff_memberships WHERE user_id=? AND store_id=? AND active FOR SHARE",actor,store);
  var settings=db.queryForList("SELECT * FROM mvp_store_settings WHERE store_id=? FOR UPDATE",store);
  return new Access(actor,store,m,settings.isEmpty()?Map.of():settings.getFirst());
 }
 Map<String,Object> one(String sql,Object...args){var rows=db.queryForList(sql,args);if(rows.size()!=1)throw new MvpProblem(404,"MVP_NOT_FOUND");return rows.getFirst();}
 void permission(UUID user,String permission){if(!identity.normalPermission(user,permission))throw new AccessDeniedException("Current target permission required");}
 static long version(Object input){if(!(input instanceof String s))throw MvpProblem.invalid();return CartSelection.version(s);}
 static void expected(Map<String,Object> row,Object input){if(((Number)row.get("version")).longValue()!=version(input))throw new MvpProblem(409,"MVP_STALE");}
 static String text(Object input,int max){if(!(input instanceof String s)||s.strip().codePointCount(0,s.strip().length())<3||s.codePointCount(0,s.length())>max||s.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))throw MvpProblem.invalid();return s.strip();}
 static void page(int page,int size){if(page<0||size<1||size>100||(long)page*size>10000)throw MvpProblem.invalid();}
 static Map<String,Object> view(Map<String,Object> row){var result=new LinkedHashMap<String,Object>();row.forEach((k,v)->result.put(k,v instanceof Timestamp t?t.toInstant().toString():v instanceof Long?v.toString():v));return result;}
 private Object canonical(Object value){if(value instanceof Map<?,?> m){var sorted=new TreeMap<String,Object>();m.forEach((k,v)->sorted.put(k.toString(),canonical(v)));return sorted;}return value;}
 UUID replay(Access a,String key,String operation,Object input){if(key==null||!key.matches("[!-~]{1,128}"))throw MvpProblem.invalid();var rows=db.queryForList("SELECT * FROM mvp_commands WHERE actor_id=? AND store_id=? AND key_hash=?",a.actor,a.store,CartSelection.hash(key));if(rows.isEmpty())return null;var r=rows.getFirst();if(!operation.equals(r.get("operation"))||!CartSelection.hash(json.json(canonical(input))).equals(r.get("request_hash")))throw new MvpProblem(409,"MVP_KEY_REUSED");return (UUID)r.get("resource_id");}
 void receipt(Access a,String key,String operation,Object input,UUID result){db.update("INSERT INTO mvp_commands(actor_id,store_id,key_hash,request_hash,operation,resource_id) VALUES (?,?,?,?,?,?)",a.actor,a.store,CartSelection.hash(key),CartSelection.hash(json.json(canonical(input))),operation,result);}
}
