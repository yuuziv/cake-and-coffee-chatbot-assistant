package vn.doancnpm.delivery.quote.domain;

import java.nio.charset.StandardCharsets;
import java.util.*;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.DeserializationFeature;

/** Closed v1 canonical identity. No owner, scope, policy, coordinates or session input. */
public record QuoteRequest(UUID destinationId, UUID destinationRevisionId, UUID reviewId, UUID consentId,
                           long expectedDestinationVersion) {
    private static final Set<String> FIELDS=Set.of("contractVersion","destinationId","destinationRevisionId",
        "reviewId","consentId","expectedDestinationVersion");
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public QuoteRequest {
        if(destinationId==null||destinationRevisionId==null||reviewId==null||consentId==null||expectedDestinationVersion<0)
            throw QuoteProblem.invalid();
    }
    public static QuoteRequest parse(String body) {
        if(body==null||body.getBytes(StandardCharsets.UTF_8).length>4096) throw QuoteProblem.invalid();
        try {
            var tree=JSON.readTree(body);
            if(!tree.isObject()||tree.size()!=FIELDS.size()) throw QuoteProblem.invalid();
            for(String field:FIELDS) if(!tree.has(field)||!tree.get(field).isString()) throw QuoteProblem.invalid();
            if(!"1".equals(tree.get("contractVersion").asString())) throw QuoteProblem.invalid();
            String version=tree.get("expectedDestinationVersion").asString();
            if(!version.matches("0|[1-9][0-9]{0,18}")) throw QuoteProblem.invalid();
            return new QuoteRequest(uuid(tree.get("destinationId").asString()),uuid(tree.get("destinationRevisionId").asString()),
                uuid(tree.get("reviewId").asString()),uuid(tree.get("consentId").asString()),Long.parseLong(version));
        } catch(QuoteProblem e) { throw e; } catch(RuntimeException e) { throw QuoteProblem.invalid(); }
    }
    private static UUID uuid(String token) {
        if(!token.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) throw QuoteProblem.invalid();
        return UUID.fromString(token);
    }
    public String canonical() {
        return "1|"+destinationId+"|"+destinationRevisionId+"|"+reviewId+"|"+consentId+"|"+expectedDestinationVersion;
    }
    public static void validateKey(String key) {
        if(key==null||!key.matches("[ -~]{1,128}")) throw QuoteProblem.invalid();
    }
}
