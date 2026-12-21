package vn.doancnpm.ownersecurity;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.security.core.context.SecurityContextHolder;
import vn.doancnpm.identity.security.IdentityPrincipal;
public class OwnerEnrollmentFilter extends OncePerRequestFilter {
 private final OwnerSecurityPolicy policy;
 public OwnerEnrollmentFilter(OwnerSecurityPolicy policy){this.policy=policy;}
 @Override protected void doFilterInternal(HttpServletRequest r,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
  var a=SecurityContextHolder.getContext().getAuthentication();String path=r.getServletPath();if(path.isEmpty())path=org.springframework.web.util.UrlPathHelper.defaultInstance.getPathWithinApplication(r);
  if(a!=null&&a.getPrincipal() instanceof IdentityPrincipal p&&policy.bound(p.id())&&!policy.active(p.id())){
   response.setHeader("X-Owner-Security-Status","OWNER_EMAIL_ENROLLMENT_REQUIRED");
   if(path.startsWith("/api/")&&!path.startsWith("/api/v1/owner/security/")&&!java.util.Set.of("/api/v1/auth/login","/api/v1/auth/logout","/api/v1/auth/csrf").contains(path)){
    response.setStatus(403);response.setHeader("Cache-Control","no-store");response.setContentType("application/json;charset=UTF-8");response.getWriter().write("{\"code\":\"OWNER_EMAIL_ENROLLMENT_REQUIRED\"}");return;
   }
  }chain.doFilter(r,response);
 }
}
