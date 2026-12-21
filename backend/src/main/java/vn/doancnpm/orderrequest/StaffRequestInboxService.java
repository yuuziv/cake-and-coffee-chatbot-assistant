package vn.doancnpm.orderrequest;

import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.catalog.domain.Money;
import vn.doancnpm.identity.application.IdentityWriteFence;

/** Store-scoped reads and explicit negative decisions only; no admission or production. */
@Service
public class StaffRequestInboxService {
    public record View(UUID id,String state,String version,Instant createdAt,Instant cancelledAt,
                       String fulfillment,String currency,String totalVnd,String subtotalVnd,String deliveryFeeVnd,
                       String intendedPaymentMethod,OrderRequestService.LineView line,List<OrderRequestService.LineView> lines,Instant declinedAt,String declineReason,boolean canDecline,boolean canAccept,UUID acceptedOrderId) {}
    public record Page(List<View> items,int page,int size,long totalElements,long totalPages) {}
    private final vn.doancnpm.common.audit.BusinessAudit audit;
    private final JdbcTemplate jdbc;
    private final OrderRequestService requests;
    private final IdentityWriteFence identity;
    private final ObjectProvider<OrderRequestStoreAuthority> sources;
    public StaffRequestInboxService(JdbcTemplate jdbc,IdentityWriteFence identity,ObjectProvider<OrderRequestStoreAuthority> sources,vn.doancnpm.common.audit.BusinessAudit audit,OrderRequestService requests) {
        this.requests=requests;this.audit=audit;this.jdbc=jdbc;this.identity=identity;this.sources=sources;
    }
    private record Access(UUID store,boolean canDecline,boolean canAccept) {}
    private Access authorizedStore(Authentication auth) {
        identity.lock(auth,Set.of());identity.requireNormalPermission(auth,"ORDER_STORE_READ");
        OrderRequestStoreAuthority.Store store;
        try {
            var source=sources.getIfUnique();
            if(source==null||(store=source.requireCurrentStore())==null)throw new IllegalStateException("Store unavailable");
        }catch(RuntimeException unavailable){throw new OrderRequestProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
        var memberships=jdbc.queryForList("SELECT store_id,can_decline,can_accept FROM order_request_staff_memberships WHERE user_id=? AND active FOR SHARE",identity.actor(auth));
        if(memberships.size()!=1||!store.storeId().equals(memberships.getFirst().get("store_id")))
            throw new AccessDeniedException("Current store membership required");
        return new Access(store.storeId(),Boolean.TRUE.equals(memberships.getFirst().get("can_decline")),Boolean.TRUE.equals(memberships.getFirst().get("can_accept")));
    }
    @Transactional
    public Page list(Authentication auth,int page,int size,String state,boolean full) {
        if(page<0||size<1||size>100||(long)page*size>Integer.MAX_VALUE||!Set.of("UNADMITTED","CUSTOMER_CANCELLED","STORE_DECLINED","ACCEPTED_AWAITING_PAYMENT").contains(state))throw OrderRequestProblem.invalid();
        var access=authorizedStore(auth); UUID store=access.store();
        String scope = " FROM order_requests WHERE store_id=? AND state=?"
            + (full ? "" : " AND line_count=1 AND fulfillment='PICKUP' AND EXISTS(SELECT 1 FROM order_request_lines l WHERE l.request_id=order_requests.id AND l.quantity=1)");
        long total=jdbc.queryForObject("SELECT count(*)" + scope,Long.class,store,state);
        var ids=jdbc.query("SELECT id" + scope + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ? FOR SHARE",(rs,n)->rs.getObject(1,UUID.class),store,state,size,(long)page*size);
        return new Page(ids.stream().map(id->read(store,id,access.canDecline(),access.canAccept())).toList(),page,size,total,total/size+(total%size==0?0:1));
    }
    @Transactional
    public View detail(Authentication auth,UUID id,boolean full) {
        var access = authorizedStore(auth);
        var view = read(access.store(),id,access.canDecline(),access.canAccept());
        if(!full && (view.line()==null || !view.fulfillment().equals("PICKUP")))
            throw new OrderRequestProblem(409,"LEGACY_VIEW_UNAVAILABLE");
        return view;
    }
    @Transactional
    public View decline(Authentication auth,UUID id,String expectedVersion,String reason) {
        long expected=vn.doancnpm.cart.domain.CartSelection.version(expectedVersion);
        String safe=reason==null||reason.isBlank()?"Quán chưa thể tiếp nhận yêu cầu này.":reason.strip();
        if(safe.codePointCount(0,safe.length())<3||safe.codePointCount(0,safe.length())>240
            ||safe.codePoints().anyMatch(Character::isISOControl)||safe.codePoints().filter(Character::isLetterOrDigit).count()<3)
            throw OrderRequestProblem.invalid();
        var access=authorizedStore(auth);
        if(!access.canDecline())throw new AccessDeniedException("Scoped decline capability required");
        var rows=jdbc.queryForList("SELECT state,version FROM order_requests WHERE id=? AND store_id=? FOR UPDATE",id,access.store());
        if(rows.isEmpty())throw new OrderRequestProblem(404,"NOT_FOUND");
        var row=rows.getFirst();
        if(!"UNADMITTED".equals(row.get("state"))||((Number)row.get("version")).longValue()!=expected)
            throw new OrderRequestProblem(409,"REQUEST_STALE");
        UUID actor=identity.actor(auth);
        jdbc.update("UPDATE order_requests SET state='STORE_DECLINED',version=version+1,declined_by=?,declined_at=clock_timestamp(),decline_reason=? WHERE id=? AND store_id=? AND state='UNADMITTED' AND version=?",actor,safe,id,access.store(),expected);
        audit.record(actor,"ORDER_REQUEST_STORE_DECLINED","ORDER_REQUEST",id,safe);
        return read(access.store(),id,false,false);
    }
    private View read(UUID store,UUID id,boolean canDecline,boolean canAccept) {
        var rows=jdbc.query("SELECT r.id,r.state,r.version,r.created_at,r.cancelled_at,r.total_vnd,r.subtotal_vnd,r.delivery_fee_vnd,r.intended_payment_method,r.declined_at,r.decline_reason,r.accepted_order_id,r.fulfillment FROM order_requests r WHERE r.id=? AND r.store_id=?",
            (rs,n)->{
                var lines=requests.lineViews(rs.getObject("id",UUID.class));
                // Legacy staff UI cannot represent multi-item/delivery; no misleading single-product summary.
                var projection=lines.size()==1&&lines.getFirst().quantity()==1?lines.getFirst():null;
                var cancelled=rs.getTimestamp("cancelled_at");
                return new View(rs.getObject("id",UUID.class),rs.getString("state"),Long.toString(rs.getLong("version")),rs.getTimestamp("created_at").toInstant(),cancelled==null?null:cancelled.toInstant(),rs.getString("fulfillment"),"VND",Money.format(rs.getLong("total_vnd")),
                    Money.format(rs.getLong("subtotal_vnd")),Money.format(rs.getLong("delivery_fee_vnd")),rs.getString("intended_payment_method"),projection,lines,rs.getTimestamp("declined_at")==null?null:rs.getTimestamp("declined_at").toInstant(),rs.getString("decline_reason"),canDecline&&"UNADMITTED".equals(rs.getString("state")),canAccept&&"UNADMITTED".equals(rs.getString("state")),rs.getObject("accepted_order_id",UUID.class));
            },id,store);
        if(rows.size()!=1)throw new OrderRequestProblem(404,"NOT_FOUND");return rows.getFirst();
    }
}
