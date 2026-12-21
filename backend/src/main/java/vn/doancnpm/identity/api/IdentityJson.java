package vn.doancnpm.identity.api;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import vn.doancnpm.identity.domain.AccountStatus;

/** Opt in only on mutation fields; no global mapper or permission-policy changes. */
public final class IdentityJson {
    private IdentityJson() {}
    /** Closed, duplicate-free input only for the self-profile mutation. */
    public static final class Profile extends ValueDeserializer<IdentityRequests.ProfileChange> {
        @Override public IdentityRequests.ProfileChange deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.START_OBJECT)) return invalid(context);
            var seen = new java.util.HashSet<String>();
            String name = null;
            Long version = null;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (!parser.hasToken(JsonToken.PROPERTY_NAME)) return invalid(context);
                String field = parser.currentName();
                if (!java.util.Set.of("displayName", "version").contains(field) || !seen.add(field)) return invalid(context);
                var token = parser.nextToken();
                if (field.equals("displayName")) {
                    if (token != JsonToken.VALUE_STRING) return invalid(context);
                    name = parser.getString();
                } else {
                    if (token != JsonToken.VALUE_NUMBER_INT) return invalid(context);
                    version = parser.getLongValue();
                }
            }
            if (seen.size() != 2) return invalid(context);
            return new IdentityRequests.ProfileChange(name, version);
        }
        private IdentityRequests.ProfileChange invalid(DeserializationContext context) {
            return context.reportInputMismatch(IdentityRequests.ProfileChange.class, "Invalid profile command");
        }
    }
    public static final class Version extends ValueDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT))
                return context.reportInputMismatch(Long.class, "Expected an integer revision");
            return parser.getLongValue();
        }
    }
    public static final class Status extends ValueDeserializer<AccountStatus> {
        @Override public AccountStatus deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                if ("ACTIVE".equals(parser.getString())) return AccountStatus.ACTIVE;
                if ("DISABLED".equals(parser.getString())) return AccountStatus.DISABLED;
            }
            return context.reportInputMismatch(AccountStatus.class, "Expected a supported named status");
        }
    }
}
