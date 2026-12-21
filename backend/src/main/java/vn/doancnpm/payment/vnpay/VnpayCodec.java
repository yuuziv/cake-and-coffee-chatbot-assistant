package vn.doancnpm.payment.vnpay;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Sandbox 2.1.0 wire protocol. Verification produces evidence, with no order mutation. */
public final class VnpayCodec {
    private static final String PAY_URL = "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html";
    public static final URI QUERY_URL = URI.create("https://sandbox.vnpayment.vn/merchant_webapi/api/transaction");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuuMMddHHmmss")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));
    private static final String HASH = "vnp_SecureHash";
    private static final List<String> QUERY_REQUEST = List.of("vnp_RequestId", "vnp_Version", "vnp_Command",
            "vnp_TmnCode", "vnp_TxnRef", "vnp_TransactionDate", "vnp_CreateDate", "vnp_IpAddr", "vnp_OrderInfo");
    private static final List<String> QUERY_RESPONSE = List.of("vnp_ResponseId", "vnp_Command",
            "vnp_ResponseCode", "vnp_Message", "vnp_TmnCode", "vnp_TxnRef", "vnp_Amount", "vnp_BankCode",
            "vnp_PayDate", "vnp_TransactionNo", "vnp_TransactionType", "vnp_TransactionStatus", "vnp_OrderInfo",
            "vnp_PromotionCode", "vnp_PromotionAmount");

    private final String merchant;
    private final SecretKeySpec key;

    public VnpayCodec(String merchant, String secret) {
        this.merchant = matching(merchant, "[A-Za-z0-9]{8}");
        if (secret == null || secret.isBlank() || secret.length() > 256)
            throw new IllegalArgumentException("Invalid Sandbox signing configuration");
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512");
    }

    public URI paymentUrl(String reference, long amountVnd, Instant created, Instant expires,
                          String clientIp, URI returnUrl) {
        return paymentUrl(reference, amountVnd, created, expires, clientIp, returnUrl, false);
    }

    public URI paymentUrl(String reference, long amountVnd, Instant created, Instant expires,
                          String clientIp, URI returnUrl, boolean qrOnly) {
        return paymentRequest(reference, amountVnd, created, expires, clientIp, returnUrl, qrOnly, "pay");
    }

    public URI qrRequest(String reference, long amountVnd, Instant created, Instant expires,
                         String clientIp, URI returnUrl) {
        return paymentRequest(reference, amountVnd, created, expires, clientIp, returnUrl, false, "genqr");
    }

    private URI paymentRequest(String reference, long amountVnd, Instant created, Instant expires,
                               String clientIp, URI returnUrl, boolean qrOnly, String command) {
        matching(reference, "[A-Za-z0-9]{1,100}");
        if (amountVnd <= 0 || amountVnd > 9_999_999_999L
                || DATE.format(created).compareTo(DATE.format(expires)) >= 0)
            throw new IllegalArgumentException("Invalid Sandbox payment window or amount");
        String callback = returnUrl.toASCIIString();
        if (returnUrl.getHost() == null || !("https".equals(returnUrl.getScheme())
                || ("http".equals(returnUrl.getScheme()) && "127.0.0.1".equals(returnUrl.getHost())))
                || returnUrl.getRawUserInfo() != null || returnUrl.getFragment() != null || callback.length() > 255)
            throw new IllegalArgumentException("Invalid Sandbox return URL");
        var fields = new LinkedHashMap<String, String>();
        fields.put("vnp_Version", "2.1.0");
        fields.put("vnp_Command", command);
        fields.put("vnp_TmnCode", merchant);
        fields.put("vnp_Amount", Long.toString(Math.multiplyExact(amountVnd, 100)));
        if (qrOnly) fields.put("vnp_BankCode", "VNPAYQR");
        fields.put("vnp_CurrCode", "VND");
        fields.put("vnp_TxnRef", reference);
        fields.put("vnp_OrderInfo", "Thanh toan don hang " + reference);
        fields.put("vnp_OrderType", "other");
        fields.put("vnp_Locale", "vn");
        fields.put("vnp_ReturnUrl", callback);
        fields.put("vnp_IpAddr", ip(clientIp));
        fields.put("vnp_CreateDate", DATE.format(created));
        fields.put("vnp_ExpireDate", DATE.format(expires));
        String encoded = canonical(fields);
        return URI.create(PAY_URL + "?" + encoded + "&" + HASH + "=" + sign(encoded));
    }

    public Map<String, String> queryRequest(String requestId, String reference, Instant paymentCreated,
                                           Instant queried, String serverIp) {
        var fields = new LinkedHashMap<String, String>();
        fields.put("vnp_RequestId", matching(requestId, "[A-Za-z0-9]{1,32}"));
        fields.put("vnp_Version", "2.1.0");
        fields.put("vnp_Command", "querydr");
        fields.put("vnp_TmnCode", merchant);
        fields.put("vnp_TxnRef", matching(reference, "[A-Za-z0-9]{1,100}"));
        fields.put("vnp_TransactionDate", DATE.format(paymentCreated));
        fields.put("vnp_CreateDate", DATE.format(queried));
        fields.put("vnp_IpAddr", ip(serverIp));
        fields.put("vnp_OrderInfo", "Truy van giao dich " + reference);
        fields.put(HASH, sign(ordered(fields, QUERY_REQUEST)));
        return Map.copyOf(fields);
    }

    /** Decode form parameters at the HTTP boundary once, preserving duplicate occurrences. */
    public Evidence verifyIpn(Map<String, List<String>> input) {
        if (input.size() > 32) throw new InvalidEvidence();
        var fields = new LinkedHashMap<String, String>();
        input.forEach((name, values) -> {
            if (!name.matches("vnp_[A-Za-z0-9]{1,40}") || values.size() != 1
                    || !values.getFirst().matches("[ -~]{0,512}")) throw new InvalidEvidence();
            fields.put(name, values.getFirst());
        });
        verify(fields.get(HASH), canonical(fields));
        return evidence(fields);
    }

    /** QueryDR uses the provider's positional checksum. Its response code is the query result. */
    public Evidence verifyQueryResponse(Map<String, String> fields, String expectedReference) {
        if (fields.size() > 32 || fields.values().stream()
                .anyMatch(value -> value == null || value.length() > 512 || value.indexOf('|') >= 0))
            throw new InvalidEvidence();
        verify(fields.get(HASH), ordered(fields, QUERY_RESPONSE));
        if (!"querydr".equals(fields.get("vnp_Command")) || !"00".equals(fields.get("vnp_ResponseCode"))
                || !"01".equals(fields.get("vnp_TransactionType"))
                || !expectedReference.equals(fields.get("vnp_TxnRef"))) throw new InvalidEvidence();
        return evidence(fields);
    }

    private Evidence evidence(Map<String, String> fields) {
        if (!merchant.equals(fields.get("vnp_TmnCode"))) throw new InvalidEvidence();
        String reference = matching(fields.get("vnp_TxnRef"), "[A-Za-z0-9]{1,100}");
        String response = matching(fields.get("vnp_ResponseCode"), "[0-9]{2}");
        String status = matching(fields.get("vnp_TransactionStatus"), "[0-9]{2}");
        long amount = Long.parseLong(matching(fields.get("vnp_Amount"), "[0-9]{1,12}"));
        boolean successful = "00".equals(response) && "00".equals(status);
        String transaction = matching(fields.get("vnp_TransactionNo"),
                successful ? "[1-9][0-9]{0,14}" : "[0-9]{1,15}");
        if (amount == 0) throw new InvalidEvidence();
        return new Evidence(reference, amount, transaction, response, status);
    }

    private void verify(String signature, String canonical) {
        if (signature == null || !signature.matches("[a-fA-F0-9]{128}")
                || !MessageDigest.isEqual(HexFormat.of().parseHex(signature), mac(canonical)))
            throw new InvalidEvidence();
    }

    private String sign(String canonical) {
        return HexFormat.of().formatHex(mac(canonical));
    }

    private byte[] mac(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(key);
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Sandbox signing unavailable", e);
        }
    }

    private static String canonical(Map<String, String> fields) {
        var sorted = new TreeMap<>(fields);
        sorted.remove(HASH);
        sorted.remove("vnp_SecureHashType");
        return sorted.entrySet().stream().filter(entry -> !entry.getValue().isEmpty())
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.US_ASCII);
    }

    private static String ordered(Map<String, String> fields, List<String> order) {
        return order.stream().map(field -> fields.getOrDefault(field, "")).collect(Collectors.joining("|"));
    }

    private static String ip(String value) {
        return matching(value, "[0-9A-Fa-f:.]{3,45}");
    }

    private static String matching(String value, String pattern) {
        if (value == null || !value.matches(pattern)) throw new InvalidEvidence();
        return value;
    }

    public record Evidence(String reference, long amountMinor, String providerTransaction,
                           String responseCode, String transactionStatus) {
        public boolean successful() {
            return "00".equals(responseCode) && "00".equals(transactionStatus);
        }
    }

    public static final class InvalidEvidence extends IllegalArgumentException {
        public InvalidEvidence() {
            super("Invalid VNPay Sandbox protocol data");
        }
    }
}
