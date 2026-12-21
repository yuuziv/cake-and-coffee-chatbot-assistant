package vn.doancnpm.assistant;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;
import vn.doancnpm.identity.domain.AccountStatus;
import vn.doancnpm.identity.infrastructure.UserRepository;
import vn.doancnpm.identity.security.IdentityPrincipal;
import vn.doancnpm.identity.security.LoginRateLimiter;
import vn.doancnpm.ownersecurity.OwnerSecurityPolicy;
@Component
public class AssistantAuthorization {
    private final UserRepository users;private final OwnerSecurityPolicy owners;
    public AssistantAuthorization(UserRepository users,OwnerSecurityPolicy owners){this.users=users;this.owners=owners;}
    record Scope(String key,String rateKey,boolean guest){@Override public String toString(){return "Scope[redacted]";}}
    Scope resolve(HttpSession session,Authentication auth){
        boolean guest=auth==null||auth instanceof AnonymousAuthenticationToken;
        if(!guest&&!(auth.isAuthenticated()&&auth.getPrincipal() instanceof IdentityPrincipal))throw denied();
        if(session==null){if(guest)return null;throw denied();}
        try{
            session.getCreationTime();
            Object stored=session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            Authentication current=stored instanceof SecurityContext context?context.getAuthentication():null;
            String actor;
            if(guest){
                if(current!=null&&!(current instanceof AnonymousAuthenticationToken))throw denied();
                actor="guest:"+session.getId();
            }else{
                IdentityPrincipal p=(IdentityPrincipal)auth.getPrincipal();
                if(current==null||!(current.getPrincipal() instanceof IdentityPrincipal q)||!p.id().equals(q.id())||p.securityEpoch()!=q.securityEpoch()||
                    users.findById(p.id()).filter(u->u.getStatus()==AccountStatus.ACTIVE&&u.getSecurityEpoch()==p.securityEpoch()&&u.getRoles().size()==1&&u.getRoles().stream().allMatch(role->"CUSTOMER".equals(role.getCode()))).isEmpty()||owners.bound(p.id()))throw denied();
                actor="customer:"+p.id()+":"+p.securityEpoch();
            }
            String rate=guest?actor:"customer:"+((IdentityPrincipal)auth.getPrincipal()).id();
            return new Scope(LoginRateLimiter.key("assistant:"+session.getId()+":"+actor),LoginRateLimiter.key(rate),guest);
        }catch(IllegalStateException invalidSession){throw denied();}
    }
    static OllamaAssistant.Failure denied(){return new OllamaAssistant.Failure(403,"FORBIDDEN");}
}
