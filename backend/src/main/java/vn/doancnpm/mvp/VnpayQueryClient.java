package vn.doancnpm.mvp;

import java.io.IOException;
import javax.net.ssl.HttpsURLConnection;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;
import vn.doancnpm.payment.vnpay.VnpayCodec;

@Component
public class VnpayQueryClient {
    private final JsonMapper json = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    public Map<String,String> fetch(Map<String,String> query) {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) VnpayCodec.QUERY_URL.toURL().openConnection();
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(12_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type","application/json");
            connection.setDoOutput(true);
            byte[] payload = json.writeValueAsBytes(query);
            connection.setFixedLengthStreamingMode(payload.length);
            try (var output = connection.getOutputStream()) { output.write(payload); }
            if (connection.getResponseCode()!=200) throw new MvpProblem(502,"VNPAY_QUERY_UNAVAILABLE");
            try (var body = connection.getInputStream()) {
                byte[] bytes = body.readNBytes(16_385);
                if (bytes.length>16_384) throw new MvpProblem(502,"VNPAY_QUERY_UNAVAILABLE");
                var value = json.readTree(bytes);
                if (value==null || !value.isObject()) throw new MvpProblem(502,"VNPAY_QUERY_UNAVAILABLE");
                var fields = new LinkedHashMap<String,String>();
                value.properties().forEach(entry -> {
                    var field = entry.getValue();
                    if (field.isString() || field.isIntegralNumber()) fields.put(entry.getKey(),field.asText());
                    else if (!field.isNull()) throw new VnpayCodec.InvalidEvidence();
                });
                return fields;
            }
        } catch (IOException | tools.jackson.core.JacksonException unavailable) {
            throw new MvpProblem(502,"VNPAY_QUERY_UNAVAILABLE");
        } finally {
            if (connection!=null) connection.disconnect();
        }
    }
}
