package vn.doancnpm.identity.security;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

public class HttpsApiFilter extends OncePerRequestFilter {
    private final TransportPolicy transport;
    public HttpsApiFilter(TransportPolicy transport) { this.transport = transport; }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        if (request.getServletPath().startsWith("/api/") && !request.isSecure() && !transport.allowsLocalHttp()) {
            SecurityErrors.write(response, 426, "HTTPS_REQUIRED"); return;
        }
        chain.doFilter(request, response);
    }
}
