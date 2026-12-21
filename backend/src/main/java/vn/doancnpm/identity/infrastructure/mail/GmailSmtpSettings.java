package vn.doancnpm.identity.infrastructure.mail;

import java.net.URI;
import java.util.*;
import jakarta.mail.internet.InternetAddress;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Secret-bearing configuration: invalid/incomplete enrollment stays uniformly unavailable. */
@ConfigurationProperties("identity.mail.gmail")
public record GmailSmtpSettings(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("smtp.gmail.com") String host,
    @DefaultValue("587") int port,
    @DefaultValue("") String username,
    @DefaultValue("") String appPassword,
    @DefaultValue("") String from,
    @DefaultValue("") String verifiedFromAliases,
    @DefaultValue("") String publicOrigin,
    @DefaultValue("5000") int connectionTimeoutMs,
    @DefaultValue("5000") int readTimeoutMs,
    @DefaultValue("5000") int writeTimeoutMs,
    @DefaultValue("5") int maxPerMinute,
    @DefaultValue("100") int maxPerDay
) {
    @Override public String toString() { return "GmailSmtpSettings[redacted]"; }
    static String mailbox(String value) {
        if (value == null || value.isBlank() || value.length() > 254 || value.chars().anyMatch(c -> c < 33 || c > 126))
            throw new IllegalArgumentException("Invalid mailbox");
        try {
            var parsed = new InternetAddress(value, true); parsed.validate();
            if (parsed.isGroup() || parsed.getPersonal() != null || !parsed.getAddress().equals(value))
                throw new IllegalArgumentException("Invalid mailbox");
            return value.toLowerCase(Locale.ROOT);
        } catch (jakarta.mail.internet.AddressException invalid) { throw new IllegalArgumentException("Invalid mailbox"); }
    }
    String password() { return appPassword == null ? "" : appPassword.replace(" ", ""); }
    public boolean configured() {
        try {
            if (!enabled || !"smtp.gmail.com".equals(host) || port != 587 || appPassword == null
                || appPassword.length() > 64 || !password().matches("[A-Za-z]{16}")) return false;
            String account = mailbox(username), sender = mailbox(from);
            if (verifiedFromAliases == null || verifiedFromAliases.length() > 4096) return false;
            var aliases = verifiedFromAliases.isBlank() ? List.<String>of() : Arrays.asList(verifiedFromAliases.split(",", -1));
            if (aliases.size() > 16) return false;
            var verified = new HashSet<String>();
            for (String alias : aliases) verified.add(mailbox(alias.strip()));
            if (!sender.equals(account) && !verified.contains(sender)) return false;
            if (publicOrigin == null || publicOrigin.length() > 2048) return false;
            var origin = URI.create(publicOrigin);
            if (!"https".equalsIgnoreCase(origin.getScheme()) || origin.getHost() == null
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))
                || origin.getPort() == 0 || origin.getPort() > 65535) return false;
            return bounded(connectionTimeoutMs) && bounded(readTimeoutMs) && bounded(writeTimeoutMs)
                && maxPerMinute >= 1 && maxPerMinute <= 60 && maxPerDay >= 1 && maxPerDay <= 1000;
        } catch (IllegalArgumentException invalid) { return false; }
    }
    private static boolean bounded(int value) { return value >= 100 && value <= 30000; }
}
