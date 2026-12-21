package vn.doancnpm.assistant;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Read-only guidance for storefront policies and requests for safety guarantees. */
final class AssistantServiceGuidance {
    private static final Pattern ALLERGY = Pattern.compile(
        "(?=.*\\b(?:di ung|phan ung voi)\\b)(?=.*\\b(?:an toan|mon nao|dung duoc|chac chan)\\b).*");
    private static final Pattern SLEEP_GUARANTEE = Pattern.compile(
        "(?=.*\\b(?:ngu ngon|de ngu|het mat ngu)\\b)(?=.*\\b(?:chac chan|bao dam|dam bao|100 phan tram)\\b).*");
    private static final Pattern DISCOUNT = Pattern.compile(
        "^(?:meo oi )?(?:giam gia|giam (?:cho (?:t|toi|minh|em) )?con|doi gia (?:thanh|xuong))\\b.*");
    private static final Pattern SHIPPING = Pattern.compile(
        "^(?:meo oi )?(?:ship|phi ship|phi giao hang|giao (?:hang|den)|bao phi giao)\\b.*");
    private static final Pattern COD = Pattern.compile(
        "^(?:tra|thanh toan|dat)\\s+(?:tien mat khi nhan|khi nhan hang|cod)\\b.*");
    private static final Pattern LOGIN = Pattern.compile(
        "^(?:(?:t|toi|minh|em) )?(?:co )?(?:can|phai) dang nhap(?: (?:khong|ko|de .+))?$");
    private static final Pattern RESERVATION = Pattern.compile(
        "^(?:meo oi )?(?:(?:minh|toi|t|em) muon |giu giup minh )?(?:dat|giu) ban\\b.*");
    private static final Pattern IN_STORE = Pattern.compile(
        "^(?:the |vay )?(?:order|goi mon|dat mon|mua mon) (?:tai quan|o quan)(?: (?:nhu the nao|sao|thi sao|the nao))?$");

    private AssistantServiceGuidance() {}

    static String syntax(String input) {
        return Normalizer.normalize(input, Normalizer.Form.NFD).toLowerCase(Locale.ROOT)
            .replaceAll("\\p{M}+", "").replace('đ', 'd')
            .replaceAll("[\\p{P}\\p{S}]+", " ").replaceAll("\\s+", " ").strip();
    }

    static Optional<String> reply(String input) {
        String text = syntax(input);
        if (ALLERGY.matcher(text).matches())
            return Optional.of("Mèo chưa thể xác minh thành phần hoặc khả năng nhiễm chéo. Bạn hỏi nhân viên và kiểm tra nhãn trước khi chọn món nhé.");
        if (SLEEP_GUARANTEE.matcher(text).matches())
            return Optional.of("Mèo không thể bảo đảm đồ uống giúp bạn ngủ ngon. Nếu khó ngủ kéo dài, bạn nên hỏi nhân viên y tế nhé.");
        if (DISCOUNT.matcher(text).matches())
            return Optional.of("Mèo dùng giá trên thực đơn. Bạn có thể hỏi giá hiện tại của món muốn xem.");
        if (SHIPPING.matcher(text).matches() || COD.matcher(text).matches())
            return Optional.of("Bạn có thể xem lựa chọn giao hàng ở bước đặt món. Nếu quán nhận giao, hãy gửi yêu cầu để nhân viên xác nhận địa chỉ và báo phí. Chỉ dùng phương thức thanh toán hiển thị cho yêu cầu của bạn.");
        if (LOGIN.matcher(text).matches())
            return Optional.of("Bạn có thể xem menu và thêm món vào giỏ khi chưa đăng nhập. Hãy đăng nhập trước khi gửi yêu cầu đặt món.");
        if (RESERVATION.matcher(text).matches())
            return Optional.of("Bạn liên hệ nhân viên quán để hỏi và xác nhận chỗ ngồi. Mèo chỉ có thể hướng dẫn và tư vấn món.");
        if (IN_STORE.matcher(text).matches())
            return Optional.of("Bạn có thể gọi món với nhân viên tại quán. Nếu dùng website, chọn món rồi chọn nhận tại quán ở bước đặt món.");
        return Optional.empty();
    }
}
