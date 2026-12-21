package vn.doancnpm.news;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import vn.doancnpm.common.audit.BusinessAudit;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

@Service
public class NewsMedia {
    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final int MAX_DIMENSION = 2048;
    private final NewsService service;
    private final JdbcTemplate db;
    private final BusinessAudit audit;

    public NewsMedia(NewsService service, JdbcTemplate db, BusinessAudit audit) {
        this.service = service;
        this.db = db;
        this.audit = audit;
    }

    record Image(byte[] png, int width, int height) {}
    record Asset(UUID id, int width, int height, String credit) {}

    @Transactional
    public Asset upload(Authentication auth, InputStream input, String credit) throws IOException {
        var access = service.owner(auth);
        if (credit.length()>180 || credit.codePoints().anyMatch(Character::isISOControl)) throw invalidImage();
        var image = decode(input.readNBytes(MAX_BYTES+1));
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO store_news_media(id,store_id,uploaded_by,png,width,height,credit) VALUES(?,?,?,?,?,?,?)",
            id,access.store(),access.actor(),image.png(),image.width(),image.height(),credit.strip());
        audit.record(access.actor(),"STORE_NEWS_MEDIA_UPLOADED","STORE_NEWS_MEDIA",id,"VALIDATED_IMAGE");
        return new Asset(id,image.width(),image.height(),credit.strip());
    }

    static Image decode(byte[] bytes) {
        if (bytes.length>MAX_BYTES) throw size();
        if (bytes.length<8) throw invalidImage();
        boolean png=(bytes[0]&255)==137 && bytes[1]=='P' && bytes[2]=='N' && bytes[3]=='G';
        boolean jpeg=(bytes[0]&255)==255 && (bytes[1]&255)==216 && (bytes[2]&255)==255;
        if (!png && !jpeg) throw invalidImage();
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalidImage();
            var reader=readers.next();
            try {
                if (!(png ? reader.getFormatName().equalsIgnoreCase("png") : reader.getFormatName().equalsIgnoreCase("jpeg")))
                    throw invalidImage();
                reader.setInput(stream,true,true);
                int width=reader.getWidth(0), height=reader.getHeight(0);
                if (width<1 || height<1 || width>MAX_DIMENSION || height>MAX_DIMENSION) throw invalidImage();
                var output=new ByteArrayOutputStream();
                if (!ImageIO.write(reader.read(0),"png",output)) throw invalidImage();
                if (output.size()>MAX_BYTES) throw size();
                return new Image(output.toByteArray(),width,height);
            } finally { reader.dispose(); }
        } catch (IOException | IllegalArgumentException ex) { throw invalidImage(); }
    }

    private static ResponseStatusException invalidImage() {return new ResponseStatusException(HttpStatus.BAD_REQUEST,"NEWS_INVALID_IMAGE");}
    private static ResponseStatusException size() {return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,"NEWS_IMAGE_TOO_LARGE");}
}
