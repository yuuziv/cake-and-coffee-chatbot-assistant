package vn.doancnpm.news;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static vn.doancnpm.news.NewsDocument.*;

final class ContentProposal {
    static final Pattern PRIVATE = Pattern.compile(
        "(?iu)[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|(?:\\d[ .()-]*){8,}|https?://|www\\.|<[^>]*>|-----BEGIN|\\b(?:bearer|password|secret|token|api[ _-]?key|mật khẩu|mã otp|cookie|cccd)\\b");
    private static final Pattern CLAIM = Pattern.compile(
        "(?iu)\\d|%|₫|\\b(?:vnd|đồng|nghìn|triệu|khuyến mãi|giảm giá|miễn phí|tặng kèm|tồn kho|còn hàng|hết hàng|an toàn|dị ứng|chữa|đảm bảo|chứng nhận|thành phần|nguyên liệu)\\b");
    private static final Pattern PRODUCT_WORD = Pattern.compile(
        "(?iu)\\b(?:cà phê|cafe|coffee|espresso|latte|mocha|cappuccino|matcha|trà|bánh|sinh tố|nước ép|cacao|cold brew)\\b");
    private static final Pattern ALIAS = Pattern.compile("\\{([PF][1-3])}");
    private static final Pattern DATE_OR_TIME = Pattern.compile(
        "(?<![0-9])(?:[0-3][0-9]/[01][0-9]/[12][0-9]{3}|(?:[01][0-9]|2[0-3]):[0-5][0-9])(?![0-9])");
    private static final Pattern STORE_TIME = Pattern.compile("(?iu)\\b(?:mở cửa|đóng cửa|nghỉ lễ|giờ phục vụ)\\b");

    record Product(String key, UUID id, String name) {}
    record Fact(String key, String value) {}

    static List<Fact> facts(String request) {
        var values=DATE_OR_TIME.matcher(request).results().map(java.util.regex.MatchResult::group)
            .filter(ContentProposal::validDateOrTime).distinct().limit(3).toList();
        return java.util.stream.IntStream.range(0,values.size()).mapToObj(i->new Fact("F"+(i+1),values.get(i))).toList();
    }

    private static boolean validDateOrTime(String value) {
        if (!value.contains("/")) return true;
        try {
            java.time.LocalDate.parse(value,java.time.format.DateTimeFormatter.ofPattern("dd/MM/uuuu")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT));
            return true;
        } catch (java.time.DateTimeException invalid) { return false; }
    }
    record Value(String message, String title, String excerpt, ArrayNode blocks) {}

    static String normalize(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT),Normalizer.Form.NFD)
            .replaceAll("\\p{M}","").replace('đ','d').replaceAll("[^a-z0-9]+"," ").strip();
    }

    static String safeContext(String value, int limit) {
        if (PRIVATE.matcher(value).find()) return "";
        return value.substring(0,Math.min(value.length(),limit));
    }

    static Value parse(String raw, List<Product> catalog, boolean selected) {
        return parse(raw,catalog,List.of(),selected);
    }

    static Value parse(String raw, List<Product> catalog, List<Fact> facts, boolean selected) {
        try {
            var root=read(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            keys(root,"message","title","excerpt","blocks");
            String message=copy(root.path("message"),1,240,catalog,facts);
            String title=optional(root.path("title"),120,catalog,facts);
            String excerpt=optional(root.path("excerpt"),300,catalog,facts);
            require(!selected || title==null && excerpt==null);
            var source=root.path("blocks");
            array(source,0,selected?1:6);
            var blocks=JSON.createArrayNode();
            source.forEach(item->blocks.add(block(item,catalog,facts,false,selected)));
            var check=JSON.createObjectNode().put("schemaVersion",1).put("title",title==null?"":title)
                .put("excerpt",excerpt==null?"":excerpt).put("category","NEWS").putNull("cover");
            check.set("blocks",blocks);
            validate(check,false);
            return new Value(message,title,excerpt,blocks);
        } catch (RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"CONTENT_AI_INVALID_PROPOSAL");
        }
    }

    private static ObjectNode block(JsonNode item,List<Product> catalog,List<Fact> facts,boolean nested,boolean selected) {
        String type=text(item.path("type"),1,16);
        var block=JSON.createObjectNode().put("id",UUID.randomUUID().toString()).put("type",type);
        var attrs=block.putObject("attrs");
        switch (type) {
            case "heading" -> {
                keys(item,"type","text");
                block.put("text",copy(item.path("text"),1,150,catalog,facts));
                attrs.put("level",2).put("align","left").put("size","lg").put("tone","primary");
            }
            case "paragraph" -> {
                keys(item,"type","text");
                block.putArray("runs").addObject().put("text",copy(item.path("text"),1,950,catalog,facts))
                    .putNull("target").putArray("marks");
                attrs.put("align","left").put("size","md").put("lineHeight","normal");
            }
            case "list" -> {
                keys(item,"type","items");
                array(item.path("items"),1,6);
                var items=block.putArray("items");
                item.path("items").forEach(line->items.add(copy(line,1,150,catalog,facts)));
                attrs.put("kind","unordered").put("spacing","normal");
            }
            case "quote" -> {
                keys(item,"type","text");
                block.put("text",copy(item.path("text"),1,300,catalog,facts)).put("attribution","");
                attrs.put("tone","muted").put("align","left");
            }
            case "button" -> {
                keys(item,"type","route");
                String route=value(item.path("route"),Set.of("SHOP","NEWS","SPACE"));
                block.put("label",switch(route) {case "SHOP"->"Xem thực đơn";case "NEWS"->"Xem bảng tin";default->"Khám phá không gian";});
                block.putObject("target").put("kind","route").put("route",route);
                attrs.put("style","primary").put("size","md").put("align","left");
            }
            case "product" -> {
                keys(item,"type","key");
                var grounded=product(text(item.path("key"),2,2),catalog);
                block.put("productId",grounded.id().toString());
                attrs.put("layout","compact");
            }
            case "image" -> {
                keys(item,"type");
                block.putNull("image");
                attrs.put("width","normal").put("ratio","natural").put("fit","contain").put("align","center");
            }
            case "columns" -> {
                require(!nested && !selected);
                keys(item,"type","columns");
                var columns=item.path("columns");
                array(columns,2,2);
                var output=block.putArray("columns");
                for (var column:columns) {
                    array(column,1,2);
                    var children=output.addArray();
                    column.forEach(child->children.add(block(child,catalog,facts,true,false)));
                }
                attrs.put("ratio","1:1");
            }
            default -> throw invalid();
        }
        return block;
    }

    private static Product product(String key,List<Product> catalog) {
        return catalog.stream().filter(item->item.key().equals(key)).findFirst().orElseThrow(NewsDocument::invalid);
    }

    private static String optional(JsonNode node,int max,List<Product> catalog,List<Fact> facts) {
        return node.isNull()?null:copy(node,1,max,catalog,facts);
    }

    private static String copy(JsonNode node,int min,int max,List<Product> catalog,List<Fact> facts) {
        String text=text(node,min,max).strip();
        for (var grounded:catalog) {
            text=Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])"+Pattern.quote(grounded.name())+"(?![\\p{L}\\p{N}])")
                .matcher(text).replaceAll(java.util.regex.Matcher.quoteReplacement("{"+grounded.key()+"}"));
        }
        var aliases=ALIAS.matcher(text);
        String withoutAliases=aliases.replaceAll("");
        require(!PRIVATE.matcher(text).find() && !CLAIM.matcher(withoutAliases).find()
            && !PRODUCT_WORD.matcher(withoutAliases).find()
            && (!STORE_TIME.matcher(withoutAliases).find() || facts.stream().anyMatch(fact->node.asText().contains("{"+fact.key()+"}"))) && withoutAliases.indexOf('{')<0 && withoutAliases.indexOf('}')<0
            && text.indexOf('<')<0 && text.indexOf('>')<0 && text.indexOf('[')<0 && text.indexOf(']')<0);
        String replaced=ALIAS.matcher(text).replaceAll(result->{
            String key=result.group(1);
            String sourced=key.startsWith("P") ? product(key,catalog).name()
                : facts.stream().filter(fact->fact.key().equals(key)).map(Fact::value).findFirst().orElseThrow(NewsDocument::invalid);
            return java.util.regex.Matcher.quoteReplacement(sourced);
        });
        require(replaced.length()<=max);
        return replaced;
    }
}
