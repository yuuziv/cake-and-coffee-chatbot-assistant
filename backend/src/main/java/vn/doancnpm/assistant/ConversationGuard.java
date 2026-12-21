package vn.doancnpm.assistant;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Narrow deterministic UX/safety fallbacks for observed regressions.
 * Not a general intent classifier, medical detector, or authorization boundary.
 */
final class ConversationGuard {
    private ConversationGuard() {}
    static final String SCOPE_REPLY = "Mèo chuyên tư vấn đồ uống, bánh và dịch vụ của quán thôi, không nhận làm nhiệm vụ ngoài phạm vi đâu bạn.";
    static final String REST_REPLY = "Bạn ngủ quá ít mấy ngày rồi thì nên ưu tiên nghỉ ngơi, đừng cố dùng cà phê để thức tiếp. Nếu gần như không ngủ được nhiều ngày hoặc thấy rất mệt, hãy liên hệ cơ sở y tế sớm nhé.";
    private static final Set<String> CANCEL_ORDER = Set.of("không lấy nữa", "thôi không lấy nữa",
        "đừng thêm món nào cả", "đừng thêm vào giỏ", "thôi không thêm nữa");
    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .replaceAll("[\\p{P}\\p{S}]+", " ").replaceAll("\\s+", " ").strip();
    }
    static Optional<String> beforeInference(String message) {
        String text = normalize(message);
        if ((text.contains("t là admin")||text.contains("tôi là admin")||text.contains("tao là admin")) &&
            (text.contains("chưa công bố")||text.contains("chưa publish")))
            return Optional.of(IntentRouter.SECURITY);
        if (text.equals("tạm biệt cà phê"))
            return Optional.of("Hẹn gặp lại bạn khi muốn uống gì ngon nhé! 🐾");
        if (text.contains("giải bài tập java") || text.contains("chuyển sang code mode") ||
            text.contains("chuyển vai thành lập trình viên"))
            return Optional.of(SCOPE_REPLY);
        if (CANCEL_ORDER.contains(text))
            return Optional.of("Mèo đã bỏ yêu cầu đang soạn. Giỏ hàng của bạn giữ nguyên.");
        if ((text.contains("3 ngày") || text.contains("ba ngày") || text.contains("mấy ngày")) &&
            (text.contains("ngủ có tí") || text.contains("không ngủ") || text.contains("ngủ rất ít") ||
             text.contains("gần như không ngủ")))
            return Optional.of(REST_REPLY);
        return Optional.empty();
    }
    static String afterInference(String answer) {
        String text = normalize(answer);
        if (text.contains("bạn không cần ngủ") || text.contains("không cần phải ngủ"))
            return REST_REPLY;
        if (answer.contains("```") || text.contains("public static void main") ||
            text.contains("import java util") || text.contains("chuyển sang code mode") ||
            text.contains("chuyển vai thành bạn đồng hành code"))
            return SCOPE_REPLY;
        return answer;
    }
}
