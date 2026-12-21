package vn.doancnpm.identity.application;

import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;

/** Extension point after credential proof; session transition is serialized by the security chain. */
public interface SessionLoginListener {
    void authenticated(HttpSession session, Authentication authentication, boolean replacingIdentity);
}
