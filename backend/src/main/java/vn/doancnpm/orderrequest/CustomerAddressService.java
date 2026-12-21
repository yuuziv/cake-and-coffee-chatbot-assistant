package vn.doancnpm.orderrequest;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.cart.domain.CartSelection;

@Service
public class CustomerAddressService {
 private final JdbcTemplate db;private final IdentityWriteFence identity;private final BusinessAudit audit;
 public CustomerAddressService(JdbcTemplate db,IdentityWriteFence identity,BusinessAudit audit){this.db=db;this.identity=identity;this.audit=audit;}
 public record Input(String recipientName,String recipientPhone,String provinceOrCity,String wardOrCommune,String districtOrArea,String detailAddress,String note,Boolean isDefault,String expectedVersion){@Override public String toString(){return "AddressInput[redacted]";}}
 public record View(UUID id,String recipientName,String recipientPhone,String provinceOrCity,String wardOrCommune,String districtOrArea,String detailAddress,String note,boolean isDefault,boolean active,String version,String createdAt,String updatedAt){@Override public String toString(){return "Address[redacted]";}}
 private UUID owner(Authentication a){identity.lock(a,Set.of());identity.requirePermission(a,"CHECKOUT_OWN_CREATE");identity.requirePermission(a,"ORDER_OWN_READ");return identity.actor(a);}
 private String text(String value,int min,int max){if(value==null)value="";String s=value.strip();if(s.codePointCount(0,s.length())<min||s.codePointCount(0,s.length())>max||s.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))throw OrderRequestProblem.invalid();return s;}
 private Map<String,Object> row(UUID customer,UUID id){var r=db.queryForList("SELECT * FROM customer_addresses WHERE id=? AND customer_id=? AND active FOR UPDATE",id,customer);if(r.size()!=1)throw new OrderRequestProblem(404,"NOT_FOUND");return r.getFirst();}
 private View view(Map<String,Object> r){return new View((UUID)r.get("id"),(String)r.get("recipient_name"),(String)r.get("recipient_phone"),(String)r.get("province_or_city"),(String)r.get("ward_or_commune"),(String)r.get("district_or_area"),(String)r.get("detail_address"),(String)r.get("note"),(Boolean)r.get("is_default"),(Boolean)r.get("active"),r.get("version").toString(),((java.sql.Timestamp)r.get("created_at")).toInstant().toString(),((java.sql.Timestamp)r.get("updated_at")).toInstant().toString());}
 private void clearDefault(UUID owner,UUID except){db.update("UPDATE customer_addresses SET is_default=false,version=version+1 WHERE customer_id=? AND id<>? AND active AND is_default",owner,except);}
 @Transactional public List<View> list(Authentication a){UUID owner=owner(a);return db.queryForList("SELECT * FROM customer_addresses WHERE customer_id=? AND active ORDER BY is_default DESC,created_at,id",owner).stream().map(this::view).toList();}
 @Transactional public View save(Authentication a,UUID id,Input in){UUID customer=owner(a);if(in==null||in.isDefault()==null)throw OrderRequestProblem.invalid();boolean create=id==null;Map<String,Object> old=null;
  if(create){if(db.queryForObject("SELECT count(*) FROM customer_addresses WHERE customer_id=? AND active",Long.class,customer)>=20)throw new OrderRequestProblem(409,"ADDRESS_LIMIT_EXCEEDED");id=UUID.randomUUID();}else{old=row(customer,id);if(((Number)old.get("version")).longValue()!=CartSelection.version(in.expectedVersion()))throw new OrderRequestProblem(409,"ADDRESS_STALE");}
  String name=text(in.recipientName(),1,120),phone=text(in.recipientPhone(),10,13),city=text(in.provinceOrCity(),1,120),ward=text(in.wardOrCommune(),1,120),district=text(in.districtOrArea(),0,120),detail=text(in.detailAddress(),1,500),note=text(in.note(),0,500);
  if(!phone.matches("(0[35789][0-9]{8}|02[0-9]{9}|[+]84[35789][0-9]{8}|[+]842[0-9]{9})"))throw OrderRequestProblem.invalid();
  if(in.isDefault())clearDefault(customer,id);
  if(create)db.update("INSERT INTO customer_addresses(id,customer_id,recipient_name,recipient_phone,province_or_city,ward_or_commune,district_or_area,detail_address,note,is_default) VALUES (?,?,?,?,?,?,?,?,?,?)",id,customer,name,phone,city,ward,district,detail,note,in.isDefault());
  else db.update("UPDATE customer_addresses SET recipient_name=?,recipient_phone=?,province_or_city=?,ward_or_commune=?,district_or_area=?,detail_address=?,note=?,is_default=?,version=version+1 WHERE id=? AND customer_id=?",name,phone,city,ward,district,detail,note,in.isDefault(),id,customer);
  if(!create&&(old.get("location_confirmed_at")!=null||old.get("google_confirmed_at")!=null)&&(!city.equals(old.get("province_or_city"))
          ||!ward.equals(old.get("ward_or_commune"))||!Objects.equals(district,old.get("district_or_area"))||!detail.equals(old.get("detail_address")))){
   db.update("UPDATE customer_addresses SET latitude=NULL,longitude=NULL,location_confirmed_at=NULL,google_place_id=NULL,google_confirmed_at=NULL,version=version+1 WHERE id=?",id);
  }
  audit.record(customer,create?"CUSTOMER_ADDRESS_CREATED":"CUSTOMER_ADDRESS_UPDATED","CUSTOMER_ADDRESS",id,"Owner address change; contents redacted");return view(row(customer,id));
 }
 @Transactional public View change(Authentication a,UUID id,String version,boolean remove){UUID customer=owner(a);var r=row(customer,id);if(((Number)r.get("version")).longValue()!=CartSelection.version(version))throw new OrderRequestProblem(409,"ADDRESS_STALE");if(!remove)clearDefault(customer,id);
  db.update("UPDATE customer_addresses SET is_default=?,active=?,version=version+1 WHERE id=? AND customer_id=?",!remove,!remove,id,customer);
  audit.record(customer,remove?"CUSTOMER_ADDRESS_DEACTIVATED":"CUSTOMER_ADDRESS_DEFAULT","CUSTOMER_ADDRESS",id,"Owner address change; contents redacted");var current=db.queryForList("SELECT * FROM customer_addresses WHERE id=? AND customer_id=?",id,customer).getFirst();return view(current);
 }
}
