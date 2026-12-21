package vn.doancnpm.identity.security;

import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.*;
import org.springframework.security.web.csrf.*;
import org.springframework.security.web.authentication.session.*;
import vn.doancnpm.identity.application.AuditWriter;
import vn.doancnpm.identity.infrastructure.UserRepository;
import java.util.List;

@Configuration @EnableMethodSecurity
public class SecurityConfiguration {
    @Bean AuthenticationManager authenticationManager(IdentityUserDetailsService details, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(details); provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }
    @Bean CsrfTokenRepository csrfTokenRepository() { return new HttpSessionCsrfTokenRepository(); }
    @Bean HttpSessionSecurityContextRepository securityContextRepository() { return new HttpSessionSecurityContextRepository(); }
    @Bean SessionAuthenticationStrategy loginSessionStrategy(CsrfTokenRepository repository) {
        return new CompositeSessionAuthenticationStrategy(List.of(new ChangeSessionIdAuthenticationStrategy(), new CsrfAuthenticationStrategy(repository)));
    }
    @Bean SecurityFilterChain identitySecurity(HttpSecurity http, CsrfTokenRepository csrf,
            HttpSessionSecurityContextRepository context, TransportPolicy transport, UserRepository users, AuditWriter audit, vn.doancnpm.ownersecurity.OwnerSecurityPolicy ownerPolicy) throws Exception {
        http.httpBasic(AbstractHttpConfigurer::disable).formLogin(AbstractHttpConfigurer::disable)
            .requestCache(AbstractHttpConfigurer::disable).cors(AbstractHttpConfigurer::disable)
            .csrf(config -> config.csrfTokenRepository(csrf))
            .sessionManagement(config -> config.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
            .securityContext(config -> config.requireExplicitSave(true).securityContextRepository(context))
            .authorizeHttpRequests(config -> config
                .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**", "/actuator/info", "/api/v1/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/catalog/categories", "/api/v1/catalog/products", "/api/v1/catalog/products/*").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/news", "/api/v1/news/*", "/api/v1/news/media/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/assistant/chat").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/assistant/conversations/*").permitAll()
                .requestMatchers(HttpMethod.DELETE, "/api/v1/assistant/conversations/*").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/cart").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/cart/items").permitAll()
                .requestMatchers(HttpMethod.PATCH, "/api/v1/cart/items/*").permitAll()
                .requestMatchers(HttpMethod.DELETE, "/api/v1/cart/items/*").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/cart/merge").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/email-verification/request",
                    "/api/v1/auth/email-verification/confirm", "/api/v1/auth/password-reset/request", "/api/v1/auth/password-reset/confirm").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/payment/vnpay/ipn").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/audit/events").authenticated()
                 .requestMatchers("/api/v1/customer/**").authenticated()
                 .requestMatchers("/api/v1/owner/security/recovery/**").permitAll()
                .requestMatchers("/api/v1/owner/security/**").authenticated()
                .requestMatchers("/api/v1/backoffice/**").authenticated()
                .requestMatchers("/api/v1/mvp/**").authenticated()
                .requestMatchers("/api/v1/staff/order-requests", "/api/v1/staff/order-requests/**").authenticated()
                .requestMatchers("/api/v1/staff/delivery-inquiries","/api/v1/staff/delivery-inquiries/**").authenticated()
                .requestMatchers("/api/v1/order-requests", "/api/v1/order-requests/**").authenticated()
                .requestMatchers(HttpMethod.PUT, "/api/v1/auth/profile").authenticated()
                .requestMatchers("/api/v1/owner/reports", "/api/v1/owner/reports/top-products", "/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/identity/**", "/api/v1/staff/catalog/**", "/api/v1/staff/operations/**", "/api/v1/demo/fulfillment/**").authenticated()
                .requestMatchers(HttpMethod.POST,"/api/v1/demo/checkout/orders/*/cancel-unpaid").authenticated()
                .anyRequest().denyAll())
            .exceptionHandling(config -> config
                .authenticationEntryPoint((request, response, failure) -> SecurityErrors.write(response, 401, "AUTHENTICATION_REQUIRED"))
                .accessDeniedHandler((request, response, failure) -> {
                    var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
                    var id = auth != null && auth.getPrincipal() instanceof IdentityPrincipal p ? p.id() : null;
                    boolean invalidCsrf = failure instanceof CsrfException;
                    audit.security(id, invalidCsrf ? "CSRF_REJECTED" : "AUTHORIZATION_DENIED", "DENIED");
                    SecurityErrors.write(response, 403, invalidCsrf ? "CSRF_INVALID" : "FORBIDDEN");
                }))
            .logout(config -> config.logoutUrl("/api/v1/auth/logout").invalidateHttpSession(true).clearAuthentication(true)
                .deleteCookies("JSESSIONID").logoutSuccessHandler((request, response, auth) -> {
                    if (auth != null && auth.getPrincipal() instanceof IdentityPrincipal p) audit.security(p.id(), "LOGOUT_SUCCEEDED", "SUCCESS");
                    response.setHeader("Cache-Control", "no-store"); response.setStatus(204);
                }))
            .addFilterBefore(new SessionTransitionFilter(), SecurityContextHolderFilter.class)
            .addFilterBefore(new HttpsApiFilter(transport), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/auth/",65536), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/identity/",65536), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/staff/catalog/",262144), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/assistant/",8192), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/cart/",32768), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/order-requests",8192), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/staff/order-requests",8192), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/staff/delivery-inquiries",8192), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/customer/",16384), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/backoffice/store-settings",16384), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/backoffice/copilot",4096), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/backoffice/news",131072) {
                @Override protected boolean shouldNotFilter(jakarta.servlet.http.HttpServletRequest request) {
                    return org.springframework.web.util.UrlPathHelper.defaultInstance
                        .getPathWithinApplication(request).equals("/api/v1/backoffice/news-media");
                }
            }, CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/mvp/",16384), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/staff/operations/",16384), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/demo/fulfillment/",16384), CsrfFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/demo/checkout/",16384), CsrfFilter.class)
            .addFilterAfter(new CurrentSessionFilter(users, audit), SecurityContextHolderFilter.class)
            .addFilterAfter(new vn.doancnpm.ownersecurity.OwnerEnrollmentFilter(ownerPolicy), CurrentSessionFilter.class)
            .addFilterBefore(new vn.doancnpm.common.web.BoundedJsonBodyFilter("/api/v1/owner/security/",65536),CsrfFilter.class);
        return http.build();
    }
}
