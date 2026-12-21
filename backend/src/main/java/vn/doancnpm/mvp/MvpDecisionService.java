package vn.doancnpm.mvp;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.core.Authentication;
import vn.doancnpm.orderrequest.StaffRequestInboxService;
@Service
public class MvpDecisionService {
 private final MvpAuthority a;private final StaffRequestInboxService inbox;private final MvpCafeService cafe;
 public MvpDecisionService(MvpAuthority a,StaffRequestInboxService inbox,MvpCafeService cafe){this.a=a;this.inbox=inbox;this.cafe=cafe;}
 @Transactional public Map<String,Object> decline(Authentication auth,UUID id,String key,String version,String reason){var s=a.access(auth,Set.of(),"can_decline","ORDER_CONFIRM");a.identity.requireNormalPermission(auth,"ORDER_STORE_READ");reason=MvpAuthority.text(reason,240);var input=Map.of("request",id,"version",version,"reason",reason);if(a.replay(s,key,"REQUEST_DECLINE",input)!=null)return cafe.request(auth,id);inbox.decline(auth,id,version,reason);a.receipt(s,key,"REQUEST_DECLINE",input,id);return cafe.request(auth,id);}
 @Transactional public Map<String,Object> escalate(Authentication auth,UUID id,String key,String version,String reason){var s=a.access(auth,Set.of(),"can_accept|can_manage_queue","ORDER_STORE_READ");reason=MvpAuthority.text(reason,240);var input=Map.of("order",id,"version",version,"reason",reason);var old=a.replay(s,key,"ESCALATE",input);if(old!=null)return MvpAuthority.view(a.one("SELECT * FROM mvp_order_incidents WHERE id=? AND store_id=?",old,s.store()));var o=a.one("SELECT * FROM mvp_orders WHERE id=? AND store_id=? FOR UPDATE",id,s.store());MvpAuthority.expected(o,version);UUID event=UUID.randomUUID();a.db.update("INSERT INTO mvp_order_incidents(id,store_id,order_id,actor_id,order_version,reason) VALUES (?,?,?,?,?,?)",event,s.store(),id,s.actor(),Long.parseLong(version),reason);a.receipt(s,key,"ESCALATE",input,event);a.audit.record(s.actor(),"MVP_ORDER_ESCALATED","MVP_ORDER",id,reason);return MvpAuthority.view(a.one("SELECT * FROM mvp_order_incidents WHERE id=?",event));}
}
