package vn.doancnpm.identity.application;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;

/** Business authority independent of legacy roles. Called only after sorted User fences on writes. */
@Service
public class StoreBusinessAuthority {
 private final JdbcTemplate db;
 public StoreBusinessAuthority(JdbcTemplate db){this.db=db;}
 public boolean installed(){return Boolean.TRUE.equals(db.queryForObject("SELECT to_regclass('store_owners') IS NOT NULL",Boolean.class));}
 public boolean owner(UUID user,UUID store){return installed()&&new vn.doancnpm.ownersecurity.OwnerSecurityPolicy(db).installed()&&Boolean.TRUE.equals(db.queryForObject("SELECT store_is_owner(?,?)",Boolean.class,user,store));}
 public void requireOwner(UUID user,UUID store){if(!owner(user,store))throw new AccessDeniedException("Verified current store Owner required");}
 public boolean manager(UUID user,UUID store){return installed()&&new vn.doancnpm.ownersecurity.OwnerSecurityPolicy(db).installed()&&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM store_manager_grants g JOIN users u ON u.id=g.user_id AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL JOIN order_request_staff_memberships m ON m.user_id=g.user_id AND m.store_id=g.store_id AND m.active WHERE g.user_id=? AND g.store_id=? AND g.active AND g.valid_until>clock_timestamp() AND store_has_owner_binding(g.owner_id,g.store_id))",Boolean.class,user,store));}
 public boolean protectedIdentity(UUID id){return installed()&&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM store_owners WHERE user_id=?) OR EXISTS(SELECT 1 FROM store_manager_grants WHERE user_id=? AND active)",Boolean.class,id,id));}
 public void protectIdentity(UUID id){if(protectedIdentity(id))throw new AccessDeniedException("Protected business identity requires dedicated Owner workflow");}
 public void manage(UUID actor,UUID store){if(!owner(actor,store)&&!manager(actor,store))throw new AccessDeniedException("Current Owner or protected Manager authority required");}
 public List<String> ceiling(UUID actor,UUID store){if(owner(actor,store))return List.of("can_stock_read","can_stock_write","can_accept","can_decline","can_cash","can_manage_queue","can_prepare","can_handover","can_deliver");if(!manager(actor,store))throw new AccessDeniedException("Current Manager required");return db.queryForList("SELECT unnest(ceiling) FROM store_manager_grants WHERE store_id=? AND user_id=?",String.class,store,actor);}
 public void target(UUID actor,UUID store,UUID target){if(actor.equals(target)||protectedIdentity(target))throw new AccessDeniedException("Protected or self target");}
 public void capabilities(UUID actor,UUID store,UUID target,Map<String,Boolean> before,Map<String,Boolean> after,boolean deactivating){
  var ceiling=ceiling(actor,store);boolean owner=owner(actor,store);
  for(String cap:after.keySet())if(!Objects.equals(before.get(cap),after.get(cap))||deactivating&&Boolean.TRUE.equals(before.get(cap))){
   if(!ceiling.contains(cap))throw new AccessDeniedException("Outside delegated ceiling");
   if(!owner&&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM store_job_grants WHERE user_id=? AND store_id=? AND capability=? AND protected)",Boolean.class,target,store,cap)))throw new AccessDeniedException("Owner-protected work grant");
  }
 }
 public void protectTechnicalActor(UUID actor){if(installed()&&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM store_manager_grants WHERE user_id=? AND active)",Boolean.class,actor)))throw new AccessDeniedException("Protected Manager uses scoped business workflows, not technical IAM writes");}
 public boolean technicalIdentity(UUID subject){return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=? AND p.code IN('IDENTITY_USERS_CREATE','IDENTITY_USERS_STATUS','IDENTITY_ROLES_ASSIGN'))",Boolean.class,subject));}
}
