package vn.doancnpm.ownersecurity;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.doancnpm.identity.application.IdentityProblem;
import vn.doancnpm.identity.application.PasswordPolicy;
@Service
public class OwnerSecurityPolicy {
 private final JdbcTemplate db;
 private final String demoMarker;
 public OwnerSecurityPolicy(JdbcTemplate db){this(db,"");}
 @Autowired
 public OwnerSecurityPolicy(JdbcTemplate db,@Value("${FULL_DEMO_MARKER:}") String demoMarker){
  this.db=db;
  this.demoMarker=demoMarker;
 }

 public void validateNewPassword(UUID owner,String password){
  if (verifiedDemoOwner(owner)) fullDemo(password);
  else strong(password);
 }

 private boolean verifiedDemoOwner(UUID owner){
  if (!demoMarker.matches("DOANCNPM_FULL_DEMO_V1:[a-f0-9]{32}")) return false;
  boolean verified=Boolean.TRUE.equals(db.queryForObject("""
          SELECT shobj_description(d.oid,'pg_database')=? AND shobj_description(r.oid,'pg_authid')=?
             AND r.rolname=current_user
             AND NOT(r.rolsuper OR r.rolcreatedb OR r.rolcreaterole OR r.rolbypassrls OR r.rolreplication)
             AND to_regclass('full_demo.seed_state') IS NOT NULL
          FROM pg_database d JOIN pg_roles r ON r.oid=d.datdba WHERE d.datname=current_database()
          """,Boolean.class,demoMarker,demoMarker));
  return verified && Boolean.TRUE.equals(db.queryForObject("""
          SELECT EXISTS(SELECT 1 FROM store_owners o JOIN owner_security s USING(store_id,user_id)
            WHERE o.user_id=? AND o.operator_reference='FULL_DEMO_OWNER_V1'
              AND s.bootstrap_operator='FULL_DEMO_OWNER_V1')
          """,Boolean.class,owner));
 }

 /** For the isolated operator after DB and role preflight, including initial fixture creation. */
 public static void fullDemo(String value){
  PasswordPolicy.validate(value);
  if(value.codePointCount(0,value.length())<8)throw new IdentityProblem(IdentityProblem.Code.INVALID_REQUEST);
 }

 public boolean installed(){return Boolean.TRUE.equals(db.queryForObject("SELECT to_regclass('owner_security') IS NOT NULL",Boolean.class));}
 public boolean bound(UUID id){return Boolean.TRUE.equals(db.queryForObject("SELECT to_regclass('store_owners') IS NOT NULL",Boolean.class))&&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM store_owners WHERE user_id=?)",Boolean.class,id));}
 public boolean active(UUID id){return !bound(id)||installed()&&Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM owner_security s JOIN users u ON u.id=s.user_id WHERE s.user_id=? AND s.state='ACTIVE' AND NOT s.temporary_password AND s.bootstrap_ready AND s.verified_email=u.email AND u.email_verified_at IS NOT NULL)",Boolean.class,id));}
 public static void strong(String value){PasswordPolicy.validate(value);if(value.codePointCount(0,value.length())<16||value.isBlank()||value.codePoints().distinct().count()<4||value.matches("(.{1,8})\\1+"))throw new OwnerSecurityProblem(400,"OWNER_STRONG_PASSWORD_REQUIRED");}
}
