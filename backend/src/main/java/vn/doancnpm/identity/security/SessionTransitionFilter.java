package vn.doancnpm.identity.security;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Session-only single-node topology: load the SecurityContext INSIDE the session transition lock. */
public class SessionTransitionFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Use the container's decoded application path, as routing does (also under a context path).
        // The security firewall still rejects ambiguous separators/normalization before this filter.
        String path = request.getServletPath();
        if (path.isEmpty()) path = org.springframework.web.util.UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        else if (request.getPathInfo() != null) path += request.getPathInfo();
        boolean transition = path.equals("/api/v1/auth/login") || path.equals("/api/v1/auth/logout")
            || path.equals("/api/v1/cart") || path.startsWith("/api/v1/cart/");
        HttpSession session = transition ? request.getSession(false) : null;
        if (session == null) { chain.doFilter(request,response); return; }
        synchronized (session) { chain.doFilter(request,response); }
    }
}
