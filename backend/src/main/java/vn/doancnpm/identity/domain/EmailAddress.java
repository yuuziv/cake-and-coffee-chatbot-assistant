package vn.doancnpm.identity.domain;

import java.util.Locale;

public final class EmailAddress {
    private EmailAddress() {}

    public static String normalize(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }
}
