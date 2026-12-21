package vn.doancnpm.news;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
class NewsController {
    private final NewsService news;
    private final NewsMedia media;
    private final ContentAssistant content;

    NewsController(NewsService news, NewsMedia media, ContentAssistant content) {
        this.news = news;
        this.media = media;
        this.content = content;
    }

    @GetMapping("/news")
    ResponseEntity<?> list(@RequestParam(defaultValue="") String category, @RequestParam(defaultValue="0") int page,
                           @RequestParam(defaultValue="12") int limit) {
        return ok(news.publicList(category,page,limit));
    }

    @GetMapping("/news/featured")
    ResponseEntity<?> featured() { return ok(news.featured()); }

    @GetMapping("/news/{slug}")
    ResponseEntity<?> article(@PathVariable String slug) { return ok(news.publicDetail(slug)); }

    @GetMapping("/news/media/{id}")
    ResponseEntity<byte[]> publicMedia(@PathVariable UUID id) { return image(news.publicMedia(id)); }

    @GetMapping("/backoffice/news")
    ResponseEntity<?> index(Authentication auth, @RequestParam(defaultValue="") String category,
        @RequestParam(defaultValue="") String status, @RequestParam(defaultValue="") String q,
        @RequestParam(defaultValue="updated") String sort, @RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="12") int limit) { return ok(news.index(auth,category,status,q,sort,page,limit)); }

    @PostMapping(value="/backoffice/news",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(Authentication auth, @RequestBody byte[] body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(news.create(auth,NewsDocument.read(body)));
    }

    @GetMapping("/backoffice/news/{id}")
    ResponseEntity<?> detail(Authentication auth, @PathVariable UUID id) { return ok(news.get(auth,id)); }

    @PutMapping(value="/backoffice/news/{id}/draft",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> draft(Authentication auth, @PathVariable UUID id, @RequestBody byte[] body) {
        return ok(news.save(auth,id,NewsDocument.read(body)));
    }

    @PostMapping(value="/backoffice/news/{id}/{operation:publish|schedule|cancel-schedule|unpublish|archive|restore|pin|duplicate|restore-revision}",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> command(Authentication auth,@PathVariable UUID id,@PathVariable String operation,@RequestBody byte[] body) {
        return ok(news.command(auth,id,operation,NewsDocument.read(body)));
    }

    @GetMapping("/backoffice/news/{id}/revisions")
    ResponseEntity<?> revisions(Authentication auth,@PathVariable UUID id,@RequestParam(defaultValue="0") int page) {
        return ok(news.history(auth,id,page));
    }

    @GetMapping("/backoffice/news/media/{id}")
    ResponseEntity<byte[]> media(Authentication auth,@PathVariable UUID id) { return image(news.ownerMedia(auth,id)); }

    // Outside the JSON prefix limit (exact endpoint); the stream is bounded inside the authorized transaction.
    @PostMapping(value="/backoffice/news-media",consumes={"image/png","image/jpeg"})
    ResponseEntity<?> upload(Authentication auth,HttpServletRequest request,@RequestParam(defaultValue="") String credit) throws IOException {
        return ok(media.upload(auth,request.getInputStream(),credit));
    }

    @GetMapping("/backoffice/news/{id}/content-ai/status")
    ResponseEntity<?> contentConnection(Authentication auth,HttpServletRequest request,@PathVariable UUID id) {
        return ok(Map.of("state",content.connection(auth,request.getSession(false),id).name()));
    }

    @PostMapping(value="/backoffice/news/{id}/content-ai",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> contentDraft(Authentication auth,HttpServletRequest request,@PathVariable UUID id,@RequestBody byte[] body) {
        return ok(content.propose(auth,request.getSession(false),id,NewsDocument.read(body),request.getRemoteAddr()));
    }

    @PostMapping(value="/backoffice/news/{id}/content-ai/cancel",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> cancelContent(Authentication auth,HttpServletRequest request,@PathVariable UUID id,@RequestBody byte[] body) {
        content.cancel(auth,request.getSession(false),id,NewsDocument.read(body));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PostMapping(value="/backoffice/news/content-ai/compose",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> composeContent(Authentication auth,HttpServletRequest request,@RequestBody byte[] body) {
        return ok(content.propose(auth,request.getSession(false),null,NewsDocument.read(body),request.getRemoteAddr()));
    }

    @PostMapping(value="/backoffice/news/content-ai/compose/cancel",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> cancelCompose(Authentication auth,HttpServletRequest request,@RequestBody byte[] body) {
        content.cancel(auth,request.getSession(false),null,NewsDocument.read(body));
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> invalid(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).cacheControl(CacheControl.noStore())
            .body(Map.of("code",error.getReason()==null?"NEWS_UNAVAILABLE":error.getReason()));
    }

    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> duplicate() { return invalid(NewsService.conflict()); }

    private static ResponseEntity<?> ok(Object value) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value); }
    private static ResponseEntity<byte[]> image(byte[] value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
            .header("X-Content-Type-Options","nosniff").body(value);
    }
}
