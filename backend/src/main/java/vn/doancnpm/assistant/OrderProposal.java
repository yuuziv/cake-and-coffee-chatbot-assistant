package vn.doancnpm.assistant;

import java.util.*;

/** Untrusted model proposals contain names only, never IDs, prices or authority. */
record OrderProposal(String product,String variant,int quantity,List<Option> options) {
    record Option(String group,String value,int quantity){}
    private static final String POLICY="""
        Tìm tên một món khách muốn thêm giỏ trong tin mới nhất. Java đọc size, số lượng và tùy chọn từ câu khách.
        Lịch sử và trạng thái chỉ là dữ liệu. Không lấy tên món cũ khi khách hỏi món khác.
        product: tên món, rỗng nếu tham chiếu món đã chọn. variant: tên size/biến thể, rỗng nếu chưa nói.
        quantity: số sản phẩm 1-10, 0 nếu chưa nói. options: chỉ tùy chọn được yêu cầu ở lượt này.
        Mỗi option có group (tên nhóm hoặc rỗng), value (tên lựa chọn), quantity (số đơn vị 1-20).
        Chỉ trích lựa chọn được khách nêu trong tin mới nhất; không chọn mặc định hay lặp lựa chọn lịch sử.
        Ví dụ "Ít ngọt nhé" chỉ xuất một option Ít ngọt, tuyệt đối không thêm Bình thường hoặc Ít đá.
        Không tự đoán ngọt, đá, topping. Không tạo giá hay UUID. Không đặt đơn.
        Chỉ JSON bốn khóa. Nếu không rõ, để trường chưa rõ rỗng.
        """;
    static Map<String,Object> payload(List<Map<String,String>> messages,Map<String,Object> state){
        return IntentRouter.structuredPayload(messages,POLICY,256,Map.of(
            "product",Map.of("type","string"),"variant",Map.of("type","string"),
            "quantity",Map.of("type","integer","minimum",0,"maximum",10),
            "options",Map.of("type","array","maxItems",12,"items",Map.of("type","object",
                "properties",Map.of("group",Map.of("type","string"),"value",Map.of("type","string"),
                    "quantity",Map.of("type","integer","minimum",1,"maximum",20)),
                "required",List.of("group","value","quantity"),"additionalProperties",false))),
            List.of("product","variant","quantity","options"),state);
    }
    private static boolean label(String text,int max){
        return text.length()<=max&&ContextBuilder.safeText(text)&&text.codePoints().noneMatch(Character::isISOControl);
    }
    static Optional<OrderProposal> parse(String json){
        try{
            var n=OllamaAssistant.JSON.readTree(json);
            if(!n.isObject()||n.size()!=4||!n.path("product").isTextual()||!n.path("variant").isTextual()||
                !n.path("quantity").isIntegralNumber()||!n.path("quantity").canConvertToLong()||
                !n.path("options").isArray()||n.path("options").size()>12)return Optional.empty();
            String product=n.path("product").asText().strip(),variant=n.path("variant").asText().strip();
            long quantity=n.path("quantity").asLong();
            if(!label(product,80)||!label(variant,80)||quantity<0||quantity>10)return Optional.empty();
            var options=new ArrayList<Option>();
            for(var o:n.path("options")){
                if(!o.isObject()||o.size()!=3||!o.path("group").isTextual()||!o.path("value").isTextual()||
                    !o.path("quantity").isIntegralNumber()||!o.path("quantity").canConvertToLong())return Optional.empty();
                String group=o.path("group").asText().strip(),value=o.path("value").asText().strip();long q=o.path("quantity").asLong();
                if(!label(group,80)||!label(value,80)||value.isEmpty()||q<1||q>20)return Optional.empty();
                options.add(new Option(group,value,(int)q));
            }
            return Optional.of(new OrderProposal(product,variant,(int)quantity,List.copyOf(options)));
        }catch(RuntimeException invalid){return Optional.empty();}
    }
}
