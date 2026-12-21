package vn.doancnpm.mvp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.awt.image.BufferedImage;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.net.ssl.HttpsURLConnection;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;

/** Sandbox-only provider request. Never logs URL, signature or QR content. */
@Component
public class VnpayQrClient {
    private final JsonMapper json=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    public String fetch(URI uri) {
        if (!"https".equals(uri.getScheme()) || !"sandbox.vnpayment.vn".equals(uri.getHost())
                || uri.getPort()!=-1 || !"/paymentv2/vpcpay.html".equals(uri.getPath())
                || uri.getUserInfo()!=null || uri.getFragment()!=null)
            throw unavailable();
        HttpsURLConnection conn=null;
        try {
            conn=(HttpsURLConnection)uri.toURL().openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept","application/json");
            if (conn.getResponseCode()!=200 || conn.getContentType()==null
                    || !conn.getContentType().toLowerCase(java.util.Locale.ROOT).startsWith("application/json"))
                throw unavailable();
            try(var input=conn.getInputStream()) {
                var bytes=input.readNBytes(8193);
                if(bytes.length>8192) throw unavailable();
                var node=json.readTree(bytes);
                if(node==null || !node.isObject() || !node.path("code").isString()
                        || !"00".equals(node.path("code").asText()) || !node.path("qrcontent").isString())
                    throw unavailable();
                return validate(node.path("qrcontent").asText());
            }
        } catch(IOException | tools.jackson.core.JacksonException failure) {
            throw unavailable();
        } finally {
            if(conn!=null) conn.disconnect();
        }
    }

    private static String validate(String content) {
        if(content==null || content.isBlank() || content.getBytes(StandardCharsets.UTF_8).length>1024
                || content.codePoints().anyMatch(Character::isISOControl)) throw unavailable();
        return content;
    }

    static String png(String content) {
        try {
            var matrix=new QRCodeWriter().encode(validate(content),BarcodeFormat.QR_CODE,320,320,
                    Map.of(EncodeHintType.MARGIN,4,EncodeHintType.CHARACTER_SET,"UTF-8"));
            var image=new BufferedImage(matrix.getWidth(),matrix.getHeight(),BufferedImage.TYPE_BYTE_BINARY);
            for(int y=0;y<matrix.getHeight();y++) for(int x=0;x<matrix.getWidth();x++)
                image.setRGB(x,y,matrix.get(x,y)?0xff000000:0xffffffff);
            var bytes=new ByteArrayOutputStream();
            if(!ImageIO.write(image,"PNG",bytes)) throw unavailable();
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch(IOException | WriterException | IllegalArgumentException failure) {
            throw unavailable();
        }
    }

    private static MvpProblem unavailable(){return new MvpProblem(502,"VNPAY_QR_UNAVAILABLE");}
}
