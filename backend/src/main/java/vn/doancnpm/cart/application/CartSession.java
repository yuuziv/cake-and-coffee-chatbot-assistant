package vn.doancnpm.cart.application;

import jakarta.servlet.http.*;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.security.IdentityPrincipal;

/** Only server-side session attributes convey guest ownership; IDs in JSON never do. */
@Component
public class CartSession implements SessionLoginListener {
    private static final String BINDING=CartSession.class.getName()+".binding", PENDING=CartSession.class.getName()+".pending";
    public record Pending(UUID source,UUID user) {}
    public static final class Owner {
        private final UUID user,binding;
        private final Pending pending;
        private final Authentication authentication;
        private Owner(UUID user,UUID binding,Pending pending,Authentication authentication) {this.user=user;this.binding=binding;this.pending=pending;this.authentication=authentication;}
        Authentication authentication() {return authentication;}
        public UUID user() {return user;}
        public UUID binding() {return binding;}
        public Pending pending() {return pending;}
        public String scope() { return (user==null?"G:":"U:")+(user==null?binding:user); }
        @Override public String toString() {return "CartOwner[redacted]";}
    }
    private final IdentityWriteFence identity;
    private final PermissionService permissions;
    private final CartStore store;
    private final TransactionTemplate tx;
    private final vn.doancnpm.common.audit.BusinessAudit audit;
    public CartSession(PermissionService permissions,CartStore store,PlatformTransactionManager manager,vn.doancnpm.common.audit.BusinessAudit audit,IdentityWriteFence identity) {
        this.identity=identity;this.permissions=permissions;this.store=store;this.tx=new TransactionTemplate(manager);this.audit=audit;
    }
    public Owner owner(HttpServletRequest request,Authentication auth,boolean write) {
        HttpSession session=request.getSession(false);
        if(auth!=null&&auth.getPrincipal() instanceof IdentityPrincipal p) {
            if(!permissions.has(auth,"CHECKOUT_OWN_CREATE")) throw new org.springframework.security.access.AccessDeniedException("FORBIDDEN");
            Pending pending=session==null?null:(Pending)session.getAttribute(PENDING);
            return new Owner(p.id(),null,pending!=null&&pending.user().equals(p.id())?pending:null,auth);
        }
        if(session==null&&write) session=request.getSession();
        UUID binding=session==null?null:(UUID)session.getAttribute(BINDING);
        if(binding==null&&write) { binding=UUID.randomUUID();session.setAttribute(BINDING,binding); }
        return new Owner(null,binding,null,null);
    }
    @Override public void authenticated(HttpSession session,Authentication auth,boolean replacingIdentity) {
        UUID binding=(UUID)session.getAttribute(BINDING);
        Pending previous=(Pending)session.getAttribute(PENDING);
        session.removeAttribute(BINDING);
        // Reauthentication to the SAME customer must not silently orphan an unresolved guest intent.
        if(replacingIdentity&&previous!=null&&auth.getPrincipal() instanceof IdentityPrincipal p
                &&previous.user().equals(p.id())&&permissions.has(auth,"CHECKOUT_OWN_CREATE")) return;
        session.removeAttribute(PENDING);
        if(replacingIdentity||binding==null||!permissions.has(auth,"CHECKOUT_OWN_CREATE")) return;
        UUID user=((IdentityPrincipal)auth.getPrincipal()).id();
        Pending pending=tx.execute(status->{
            identity.lock(auth,java.util.Set.of());
            identity.requirePermission(auth,"CHECKOUT_OWN_CREATE");
            var source=store.find(null,binding);
            if(source==null) return null;
            source=store.get(source.id(),true);
            if(!source.state().equals("ACTIVE")) return null;
            int created=store.jdbc().update("INSERT INTO cart_merge_intents(source_cart_id,user_id) VALUES (?,?) ON CONFLICT DO NOTHING",source.id(),user);
            if(created==1) audit.record(user,"CART_GUEST_CLAIMED","CART",source.id(),"Authenticated session guest claim");
            UUID claimed=store.jdbc().queryForObject("SELECT user_id FROM cart_merge_intents WHERE source_cart_id=?",UUID.class,source.id());
            return user.equals(claimed)?new Pending(source.id(),user):null;
        });
        if(pending!=null) session.setAttribute(PENDING,pending);
    }
}
