package vn.doancnpm.cart.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.catalog.application.CatalogSelectionService.*;

/** Canonicalizer v1. UTF-8 JSON arrays are unambiguous; purchased quantity is not line identity. */
public record CartSelection(UUID variantId,List<Choice> choices,List<Text> texts) {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    public static CartSelection of(UUID variant,List<Choice> choices,List<Text> texts) {
        if(variant==null) throw CartProblem.invalid();
        return normalized(variant,choices,texts);
    }
    public static CartSelection configuration(List<Choice> choices,List<Text> texts) {return normalized(null,choices,texts);}
    private static CartSelection normalized(UUID variant,List<Choice> choices,List<Text> texts) {
        if(choices==null||texts==null||choices.size()>100||texts.size()>10) throw CartProblem.invalid();
        Set<UUID> values=new HashSet<>(),groups=new HashSet<>();
        for(var c:choices) if(c==null||c.valueId()==null||c.quantity()<1||c.quantity()>20||!values.add(c.valueId())) throw CartProblem.invalid();
        for(var t:texts) if(t==null||t.groupId()==null||t.text()==null||t.text().isBlank()
            ||t.text().codePointCount(0,t.text().length())>2048||!groups.add(t.groupId())) throw CartProblem.invalid();
        return new CartSelection(variant,
            choices.stream().sorted(Comparator.comparing(c->c.valueId().toString())).toList(),
            texts.stream().map(t->new Text(t.groupId(),t.text().strip())).sorted(Comparator.comparing(t->t.groupId().toString())).toList());
    }
    public String encoded() { return JSON.writeValueAsString(this); }
    public String fingerprint() { return hash(encoded()); }
    public static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public static long version(String s) {
        if(s==null||!s.matches("0|[1-9][0-9]{0,18}")) throw CartProblem.invalid();
        try { return Long.parseLong(s); } catch(NumberFormatException failure) { throw CartProblem.invalid(); }
    }
    @Override public String toString() { return "CartSelection[redacted]"; }
}
