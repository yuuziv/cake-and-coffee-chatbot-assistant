package vn.doancnpm.ownersecurity;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.doancnpm.identity.application.IdentityMailGateway;
@Service
public class OwnerNoticeSender {
 private final JdbcTemplate db;private final IdentityMailGateway mail;
 public OwnerNoticeSender(JdbcTemplate db,IdentityMailGateway mail){this.db=db;this.mail=mail;}
 @Transactional(propagation=Propagation.REQUIRES_NEW)
 public void send(UUID id){var rows=db.queryForList("SELECT * FROM owner_security_notices WHERE id=? FOR UPDATE",id);if(rows.isEmpty())return;var n=rows.getFirst();if("SENT".equals(n.get("status"))||((Number)n.get("attempts")).intValue()>=3)return;
  String status="FAILED";try{if(mail.available()){mail.sendOwner((String)n.get("recipient"),IdentityMailGateway.OwnerPurpose.SECURITY_NOTICE,"");status="SENT";}}catch(RuntimeException ignored){}
  db.update("UPDATE owner_security_notices SET status=?,attempts=attempts+1 WHERE id=?",status,id);
 }
}
