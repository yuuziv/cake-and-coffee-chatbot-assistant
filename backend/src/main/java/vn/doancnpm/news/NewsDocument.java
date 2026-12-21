package vn.doancnpm.news;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

final class NewsDocument {
    static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();

    static JsonNode read(byte[] content) {
        try { return JSON.readTree(content); }
        catch (JacksonException ex) { throw invalid(); }
    }
    static final Set<String> CATEGORIES = Set.of("NEWS", "PROMOTION", "PRODUCT", "EVENT", "ANNOUNCEMENT", "STORY");
    static final String SLUG = "[a-z0-9]+(?:-[a-z0-9]+)*";
    private static final Set<String> ALIGN = Set.of("left", "center", "right");
    private static final Set<String> SIZE = Set.of("xs", "sm", "md", "lg", "xl", "2xl");
    private static final Set<String> TONE = Set.of("primary", "muted", "accent");
    private static final Set<String> RATIO = Set.of("natural", "1:1", "4:3", "16:9");

    record References(Set<UUID> media, Set<UUID> products) {}

    static References validate(JsonNode doc, boolean publishing) {
        keys(doc, "schemaVersion", "title", "excerpt", "category", "cover", "blocks");
        number(doc.path("schemaVersion"), 1, 1);
        text(doc.path("title"), publishing ? 1 : 0, 120);
        text(doc.path("excerpt"), 0, 300);
        value(doc.path("category"), CATEGORIES);
        var media = new HashSet<UUID>();
        var products = new HashSet<UUID>();
        var ids = new HashSet<UUID>();
        var cover = doc.path("cover");
        if (!cover.isNull()) media.add(image(cover, publishing));
        else require(!publishing);
        var blocks = doc.path("blocks");
        array(blocks, publishing ? 1 : 0, 60);
        blocks.forEach(block -> block(block, publishing, false, ids, media, products));
        require(ids.size() <= 80);
        return new References(Set.copyOf(media), Set.copyOf(products));
    }

    private static void block(JsonNode node, boolean publish, boolean nested, Set<UUID> ids, Set<UUID> media, Set<UUID> products) {
        require(ids.add(uuid(node.path("id"))));
        var type = text(node.path("type"), 1, 20);
        var attrs = node.path("attrs");
        switch (type) {
            case "heading" -> {
                keys(node, "id", "type", "attrs", "text");
                keys(attrs, "level", "size", "align", "tone");
                number(attrs.path("level"), 2, 4);
                value(attrs.path("size"), SIZE);
                value(attrs.path("align"), ALIGN);
                value(attrs.path("tone"), TONE);
                text(node.path("text"), publish ? 1 : 0, 200);
            }
            case "paragraph" -> {
                keys(node, "id", "type", "attrs", "runs");
                keys(attrs, "align", "size", "lineHeight");
                value(attrs.path("align"), ALIGN);
                value(attrs.path("size"), SIZE);
                value(attrs.path("lineHeight"), Set.of("compact", "normal", "relaxed"));
                var runs = node.path("runs");
                array(runs, 1, 40);
                int length = 0;
                for (var run : runs) {
                    keys(run, "text", "marks", "target");
                    var string = text(run.path("text"), 0, 4000);
                    length += string.codePointCount(0, string.length());
                    var marks = run.path("marks");
                    array(marks, 0, 3);
                    var seen = new HashSet<String>();
                    for (var mark : marks) require(seen.add(value(mark, Set.of("bold", "italic", "underline"))));
                    if (!run.path("target").isNull()) target(run.path("target"), products, publish);
                }
                require(length <= 4000 && (!publish || length > 0));
            }
            case "list" -> {
                keys(node, "id", "type", "attrs", "items");
                keys(attrs, "kind", "spacing");
                value(attrs.path("kind"), Set.of("ordered", "unordered"));
                value(attrs.path("spacing"), Set.of("compact", "normal"));
                var items = node.path("items");
                array(items, 1, 20);
                items.forEach(item -> text(item, publish ? 1 : 0, 300));
            }
            case "quote" -> {
                keys(node, "id", "type", "attrs", "text", "attribution");
                keys(attrs, "tone", "align");
                value(attrs.path("tone"), TONE);
                value(attrs.path("align"), ALIGN);
                text(node.path("text"), publish ? 1 : 0, 1200);
                text(node.path("attribution"), 0, 120);
            }
            case "image" -> {
                keys(node, "id", "type", "attrs", "image");
                keys(attrs, "width", "ratio", "fit", "align");
                value(attrs.path("width"), Set.of("narrow", "normal", "wide", "full"));
                value(attrs.path("ratio"), RATIO);
                value(attrs.path("fit"), Set.of("cover", "contain"));
                value(attrs.path("align"), ALIGN);
                if (node.path("image").isNull()) require(!publish);
                else media.add(image(node.path("image"), publish));
            }
            case "gallery" -> {
                keys(node, "id", "type", "attrs", "images");
                keys(attrs, "columns", "ratio");
                number(attrs.path("columns"), 2, 3);
                value(attrs.path("ratio"), RATIO);
                images(node.path("images"), publish, media::add);
            }
            case "button" -> {
                keys(node, "id", "type", "attrs", "label", "target");
                keys(attrs, "style", "size", "align");
                value(attrs.path("style"), Set.of("primary", "secondary", "outline"));
                value(attrs.path("size"), Set.of("sm", "md", "lg"));
                value(attrs.path("align"), ALIGN);
                text(node.path("label"), publish ? 1 : 0, 80);
                target(node.path("target"), products, publish);
            }
            case "product" -> {
                keys(node, "id", "type", "attrs", "productId");
                keys(attrs, "layout");
                value(attrs.path("layout"), Set.of("compact", "card"));
                if (node.path("productId").isNull()) require(!publish);
                else products.add(uuid(node.path("productId")));
            }
            case "divider" -> {
                keys(node, "id", "type", "attrs");
                keys(attrs, "style");
                value(attrs.path("style"), Set.of("subtle", "ornament"));
            }
            case "spacer" -> {
                keys(node, "id", "type", "attrs");
                keys(attrs, "size");
                require(Set.of(8, 16, 24, 32, 48).contains(number(attrs.path("size"), 8, 48)));
            }
            case "columns" -> {
                require(!nested);
                keys(node, "id", "type", "attrs", "columns");
                keys(attrs, "ratio");
                value(attrs.path("ratio"), Set.of("1:1", "1:2", "2:1"));
                var columns = node.path("columns");
                array(columns, 2, 2);
                for (var column : columns) {
                    array(column, 0, 8);
                    column.forEach(child -> block(child, publish, true, ids, media, products));
                }
            }
            default -> throw invalid();
        }
    }

    private static void images(JsonNode images, boolean publish, Consumer<UUID> accept) {
        array(images, publish ? 2 : 0, 6);
        images.forEach(item -> accept.accept(image(item, publish)));
    }

    private static UUID image(JsonNode node, boolean publishing) {
        keys(node, "assetId", "alt", "caption", "decorative");
        require(node.path("decorative").isBoolean());
        text(node.path("alt"), publishing && !node.path("decorative").asBoolean() ? 1 : 0, 180);
        text(node.path("caption"), 0, 240);
        return uuid(node.path("assetId"));
    }

    private static void target(JsonNode node, Set<UUID> products, boolean publish) {
        switch (text(node.path("kind"), 1, 10)) {
            case "route" -> {
                keys(node, "kind", "route");
                value(node.path("route"), Set.of("SHOP", "NEWS", "SPACE"));
            }
            case "product" -> {
                keys(node, "kind", "productId");
                if (publish || !"".equals(node.path("productId").asText())) products.add(uuid(node.path("productId")));
            }
            case "news" -> {
                keys(node, "kind", "slug");
                var slug = text(node.path("slug"), publish ? 1 : 0, 100);
                require(slug.isEmpty() || slug.matches(SLUG));
            }
            default -> throw invalid();
        }
    }

    static void keys(JsonNode node, String... names) {
        require(node != null && node.isObject() && node.size() == names.length);
        for (String name : names) require(node.has(name));
    }

    static void array(JsonNode node, int min, int max) {
        require(node.isArray() && node.size() >= min && node.size() <= max);
    }

    static UUID uuid(JsonNode node) {
        var raw = text(node, 36, 36);
        try {
            var id = UUID.fromString(raw);
            require(id.toString().equals(raw));
            return id;
        } catch (IllegalArgumentException ex) { throw invalid(); }
    }

    static String text(JsonNode node, int min, int max) {
        require(node.isTextual());
        var value = node.asText();
        require(value.codePointCount(0, value.length()) <= max
            && value.strip().codePointCount(0, value.strip().length()) >= min
            && value.codePoints().noneMatch(cp -> (Character.isISOControl(cp) && cp != '\n' && cp != '\t') || cp >= 0xd800 && cp <= 0xdfff));
        return value;
    }

    static String value(JsonNode node, Set<String> allowed) {
        var value = text(node, 1, 32);
        require(allowed.contains(value));
        return value;
    }

    static int number(JsonNode node, int min, int max) {
        require(node.isIntegralNumber() && node.canConvertToInt() && node.asInt() >= min && node.asInt() <= max);
        return node.asInt();
    }

    static void require(boolean valid) { if (!valid) throw invalid(); }
    static ResponseStatusException invalid() { return new ResponseStatusException(HttpStatus.BAD_REQUEST, "NEWS_INVALID_DOCUMENT"); }
}
