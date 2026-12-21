package vn.doancnpm.news;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.identity.application.StoreBusinessAuthority;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static vn.doancnpm.news.NewsDocument.*;

@Service
public class NewsService {
    private static final String STATUS = """
        CASE WHEN p.archived_at IS NOT NULL THEN 'ARCHIVED'
             WHEN l.id IS NOT NULL THEN 'PUBLISHED'
             WHEN p.scheduled_at > transaction_timestamp() THEN 'SCHEDULED'
             WHEN p.ever_published OR p.published_revision IS NOT NULL OR p.scheduled_revision IS NOT NULL THEN 'UNPUBLISHED'
             ELSE 'DRAFT' END
        """;
    private static final String ADMIN = """
        SELECT p.*, l.document AS live, l.published_at AS live_at,
          CASE WHEN p.scheduled_at > transaction_timestamp() THEN p.scheduled_at END AS pending_at,
        """ + STATUS + " AS lifecycle FROM store_news_posts p LEFT JOIN store_news_current_public l ON l.id=p.id ";
    private static final String SUMMARY = """
        SELECT slug,pin,published_at,jsonb_build_object('title',document->'title','excerpt',document->'excerpt',
            'category',document->'category','cover',document->'cover','schemaVersion',1) AS document
        FROM store_news_current_public
        """;
    private static final String PUBLIC_ORDER = " ORDER BY pin NULLS LAST,published_at DESC,id DESC LIMIT ? OFFSET ?";
    private static final Set<String> STATES = Set.of("DRAFT","SCHEDULED","PUBLISHED","ARCHIVED","UNPUBLISHED");
    private final JdbcTemplate db;
    private final IdentityWriteFence identity;
    private final StoreBusinessAuthority authority;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;
    private final BusinessAudit audit;

    public NewsService(JdbcTemplate db, IdentityWriteFence identity, StoreBusinessAuthority authority,
                       ObjectProvider<OrderRequestStoreAuthority> stores, BusinessAudit audit) {
        this.db = db;
        this.identity = identity;
        this.authority = authority;
        this.stores = stores;
        this.audit = audit;
    }

    record Access(UUID store, UUID actor) {}
    private record ExpiredPin(UUID id, long version) {}
    record Page<T>(List<T> items, boolean hasNext) {}
    record Article(String slug, Integer pin, String publishedAt, JsonNode document) {}
    record Post(UUID id, String slug, String version, String status, Integer pin, boolean slugLocked,
                String updatedAt, String publishedAt, String scheduledAt, JsonNode draft, JsonNode live, boolean draftChanged) {}
    record IndexRow(UUID id, String slug, String version, String status, Integer pin, String updatedAt,
                    String publishedAt, String scheduledAt, String title, String category, JsonNode cover, boolean draftChanged) {}
    record Revision(UUID id, long sequence, String createdAt, JsonNode document) {}

    private UUID activeStore() {
        var resolver = stores.getIfUnique();
        if (resolver == null || !Boolean.TRUE.equals(db.queryForObject("SELECT to_regclass('store_news_posts') IS NOT NULL", Boolean.class)))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "NEWS_UNAVAILABLE");
        try {
            return resolver.requireCurrentStore().storeId();
        } catch (IllegalStateException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "NEWS_STORE_UNAVAILABLE");
        }
    }

    Access owner(Authentication auth) {
        identity.lock(auth, Set.of());
        UUID store = activeStore();
        UUID actor = identity.actor(auth);
        authority.requireOwner(actor, store);
        return new Access(store, actor);
    }

    @Transactional
    public Page<Article> publicList(String category, int page, int limit) {
        filters(category, page, limit);
        var items = db.query(SUMMARY + " WHERE store_id=? AND (?='' OR document->>'category'=?)" + PUBLIC_ORDER,
            NewsService::article, activeStore(), category, category, limit + 1, page * limit);
        return page(items, limit);
    }

    @Transactional
    public List<Article> featured() {
        return db.query(SUMMARY + " WHERE store_id=?" + PUBLIC_ORDER, NewsService::article, activeStore(), 3, 0);
    }

    @Transactional
    public Article publicDetail(String slug) {
        return one(db.query("SELECT slug,pin,published_at,document FROM store_news_current_public WHERE store_id=? AND slug=?",
            NewsService::article, activeStore(), slug));
    }

    @Transactional
    public byte[] publicMedia(UUID id) {
        UUID store = activeStore();
        return one(db.query("""
            SELECT m.png FROM store_news_media m WHERE m.store_id=? AND m.id=?
            AND EXISTS (SELECT FROM store_news_current_public p WHERE p.store_id=m.store_id AND m.id=ANY(p.media_ids))
            """, (rs, index) -> rs.getBytes(1), store, id));
    }

    @Transactional
    public byte[] ownerMedia(Authentication auth, UUID id) {
        return one(db.query("SELECT png FROM store_news_media WHERE store_id=? AND id=?",
            (rs, index) -> rs.getBytes(1), owner(auth).store(), id));
    }

    @Transactional
    public Page<IndexRow> index(Authentication auth, String category, String status, String search, String sort, int page, int limit) {
        var access = owner(auth);
        filters(category, page, limit);
        require(status.isEmpty() || STATES.contains(status));
        require(search.length() <= 120);
        String order = switch (sort) {
            case "updated" -> "updated_at DESC,id DESC";
            case "published" -> "live_at DESC NULLS LAST,updated_at DESC,id DESC";
            default -> throw invalid();
        };
        var items = db.query("SELECT id,slug,version,lifecycle,pin,updated_at,live_at,pending_at,draft->>'title' AS title,"
            + "draft->>'category' AS category,draft->'cover' AS cover,(live IS NOT NULL AND draft<>live) AS draft_changed FROM (" + ADMIN
            + ") entries WHERE store_id=? AND (?='' OR draft->>'category'=?) AND (?='' OR lifecycle=?)"
            + " AND position(lower(?) in lower(slug || ' ' || (draft->>'title')))>0 ORDER BY " + order + " LIMIT ? OFFSET ?",
            (rs, i) -> new IndexRow(rs.getObject("id",UUID.class),rs.getString("slug"),rs.getString("version"),
                rs.getString("lifecycle"),rs.getObject("pin",Integer.class),timestamp(rs,"updated_at"),timestamp(rs,"live_at"),
                timestamp(rs,"pending_at"),rs.getString("title"),rs.getString("category"),json(rs,"cover"),rs.getBoolean("draft_changed")),
            access.store(),category,category,status,status,search.strip(),limit+1,page*limit);
        return page(items, limit);
    }

    record ContentAccess(UUID actor, String version) {}

    @Transactional
    public ContentAccess contentAccess(Authentication auth, UUID postId) {
        var access = owner(auth);
        if(postId==null) return new ContentAccess(access.actor(),"0");
        return one(db.query("SELECT version,archived_at FROM store_news_posts WHERE store_id=? AND id=?", (rs,index)->{
            if (rs.getObject("archived_at")!=null) throw conflict();
            return new ContentAccess(access.actor(),rs.getString("version"));
        },access.store(),postId));
    }

    public record CopilotArticle(UUID id,String title,String slug,String status) {}

    @Transactional
    public List<CopilotArticle> copilotArticles(Authentication auth,String search) {
        return index(auth,"","",search,"updated",0,5).items().stream()
            .map(row->new CopilotArticle(row.id(),row.title(),row.slug(),row.status())).toList();
    }

    @Transactional
    public Post get(Authentication auth, UUID id) { return post(owner(auth),id); }

    @Transactional
    public Post create(Authentication auth, JsonNode input) {
        return create(owner(auth),input,"CREATED");
    }

    private Post create(Access access, JsonNode input, String action) {
        keys(input,"id","slug","document");
        UUID id = uuid(input.path("id"));
        String slug = slug(input.path("slug"));
        JsonNode draft = input.path("document");
        validateRefs(access,draft,false);
        int inserted = db.update("""
            INSERT INTO store_news_posts(id,store_id,slug,draft) VALUES(?,?,?,?::jsonb)
            ON CONFLICT (id) DO NOTHING
            """,id,access.store(),slug,draft.toString());
        if (inserted == 0) {
            var existing = post(access,id);
            if (!existing.version().equals("0") || !existing.slug().equals(slug) || !existing.draft().equals(draft)) throw conflict();
            return existing;
        }
        record(access,id,action,0);
        return post(access,id);
    }

    @Transactional
    public Post save(Authentication auth, UUID id, JsonNode input) {
        keys(input,"expectedVersion","slug","document","snapshot");
        var access = owner(auth);
        var current = lock(access,id,input);
        require(!current.status().equals("ARCHIVED"));
        String slug = slug(input.path("slug"));
        if (current.slugLocked() && !slug.equals(current.slug())) throw conflict();
        var draft = input.path("document");
        var refs = validateRefs(access,draft,false);
        require(input.path("snapshot").isBoolean());
        long next = Long.parseLong(current.version())+1;
        db.update("UPDATE store_news_posts SET slug=?,draft=?::jsonb WHERE id=?",slug,draft.toString(),id);
        if (input.path("snapshot").asBoolean()) snapshot(access,id,next,draft,refs);
        return changed(access,id,"DRAFT_SAVED",next);
    }

    @Transactional
    public List<Revision> history(Authentication auth, UUID id, int page) {
        var access = owner(auth);
        post(access,id);
        filters("", page, 10);
        return db.query("""
            SELECT id,seq,created_at,document FROM store_news_revisions
            WHERE post_id=? ORDER BY seq DESC LIMIT 10 OFFSET ?
            """, (rs,i) -> revision(rs),id,page*10);
    }

    @Transactional
    public Post command(Authentication auth, UUID id, String command, JsonNode input) {
        var access = owner(auth);
        if (command.equals("pin")) db.execute("SELECT pg_advisory_xact_lock(590013)");
        var current = lock(access,id,input);
        long version = Long.parseLong(current.version())+1;
        if (current.status().equals("ARCHIVED") && !Set.of("restore","duplicate").contains(command)) throw conflict();
        switch (command) {
            case "publish", "schedule" -> publish(access,current,command,input);
            case "cancel-schedule" -> {
                keys(input,"expectedVersion");
                db.update("UPDATE store_news_posts SET scheduled_revision=NULL,scheduled_at=NULL,scheduled_until=NULL WHERE id=?",id);
            }
            case "unpublish", "archive" -> {
                keys(input,"expectedVersion");
                db.update("""
                    UPDATE store_news_posts SET published_revision=NULL,published_at=NULL,visible_until=NULL,
                    scheduled_revision=NULL,scheduled_at=NULL,scheduled_until=NULL,pin=NULL,
                    archived_at=CASE WHEN ? THEN transaction_timestamp() ELSE NULL END WHERE id=?
                    """,command.equals("archive"),id);
            }
            case "restore" -> {
                keys(input,"expectedVersion");
                if (!current.status().equals("ARCHIVED")) throw conflict();
                db.update("UPDATE store_news_posts SET archived_at=NULL WHERE id=?",id);
            }
            case "restore-revision" -> {
                keys(input,"expectedVersion","revisionId");
                var restored = loadRevision(id,uuid(input.path("revisionId"))).document();
                var refs = validateRefs(access,restored,false);
                db.update("UPDATE store_news_posts SET draft=?::jsonb WHERE id=?",restored.toString(),id);
                snapshot(access,id,version,restored,refs);
            }
            case "pin" -> {
                keys(input,"expectedVersion","rank");
                Integer rank = input.path("rank").isNull() ? null : number(input.path("rank"),1,3);
                if (rank != null && !current.status().equals("PUBLISHED")) throw conflict();
                db.query("""
                    UPDATE store_news_posts p SET pin=NULL,version=version+1,updated_at=transaction_timestamp()
                    WHERE store_id=? AND pin IS NOT NULL AND id<>?
                    AND NOT EXISTS (SELECT FROM store_news_current_public WHERE id=p.id)
                    RETURNING id,version
                    """,(rs,index)->new ExpiredPin(rs.getObject("id",UUID.class),rs.getLong("version")),access.store(),id)
                    .forEach(pin -> record(access,pin.id(),"PIN_RELEASED",pin.version()));
                db.update("UPDATE store_news_posts SET pin=? WHERE id=?",rank,id);
            }
            case "duplicate" -> {
                keys(input,"expectedVersion","id","slug");
                var copy = JSON.readTree(current.draft().toString());
                renewIds(copy.path("blocks"));
                var create = JSON.createObjectNode().put("id",uuid(input.path("id")).toString()).put("slug",slug(input.path("slug")));
                create.set("document",copy);
                return create(access,create,"DUPLICATED");
            }
            default -> throw missing();
        }
        return changed(access,id,command.toUpperCase(java.util.Locale.ROOT).replace('-','_'),version);
    }

    private void publish(Access access, Post current, String command, JsonNode input) {
        boolean scheduling = command.equals("schedule");
        if (scheduling) keys(input,"expectedVersion","revisionId","at","until");
        else keys(input,"expectedVersion","revisionId","until");
        var revision = loadRevision(current.id(),uuid(input.path("revisionId")));
        validateRefs(access,revision.document(),true);
        var now = db.queryForObject("SELECT transaction_timestamp()",OffsetDateTime.class);
        OffsetDateTime at = scheduling ? instant(input.path("at")) : now;
        OffsetDateTime until = input.path("until").isNull() ? null : instant(input.path("until"));
        require(at != null && (!scheduling || at.isAfter(now)) && (until == null || until.isAfter(at)));
        if (scheduling) {
            db.update("UPDATE store_news_posts SET scheduled_revision=?,scheduled_at=?,scheduled_until=? WHERE id=?",
                revision.id(),at,until,current.id());
        } else {
            db.update("""
                UPDATE store_news_posts SET published_revision=?,published_at=?,visible_until=?,ever_published=true,
                scheduled_revision=NULL,scheduled_at=NULL,scheduled_until=NULL WHERE id=?
                """,revision.id(),at,until,current.id());
        }
    }

    private Post lock(Access access, UUID id, JsonNode input) {
        var version = text(input.path("expectedVersion"),1,19);
        require(version.matches("0|[1-9][0-9]{0,18}"));
        var current = one(db.queryForList("SELECT version::text FROM store_news_posts WHERE store_id=? AND id=? FOR UPDATE",
            String.class,access.store(),id));
        if (!current.equals(version)) throw conflict();
        db.update("""
            UPDATE store_news_posts SET published_revision=scheduled_revision,published_at=scheduled_at,visible_until=scheduled_until,
              scheduled_revision=NULL,scheduled_at=NULL,scheduled_until=NULL,ever_published=true
            WHERE id=? AND scheduled_at<=transaction_timestamp()
            """,id);
        return post(access,id);
    }

    private References validateRefs(Access access, JsonNode document, boolean publishing) {
        var refs = validate(document,publishing);
        if (!refs.media().isEmpty()) {
            long count = countIds("SELECT count(*) FROM store_news_media WHERE store_id=? AND id=ANY(?::uuid[])",
                access.store(), refs.media());
            require(count == refs.media().size());
        }
        // Render product references through the existing public Catalog endpoint. A later unpublish removes the card.
        if (publishing && !refs.products().isEmpty()) {
            long count = countIds("""
                SELECT count(*) FROM products p JOIN categories c ON c.id=p.category_id
                WHERE ?::uuid IS NOT NULL AND p.id=ANY(?::uuid[]) AND p.status='PUBLISHED' AND c.active
                AND EXISTS (SELECT FROM product_variants v WHERE v.product_id=p.id AND v.active)
                """,access.store(),refs.products());
            require(count == refs.products().size());
        }
        return refs;
    }

    private long countIds(String sql, UUID store, Set<UUID> ids) {
        return db.queryForObject(sql,Long.class,store,uuidArray(ids));
    }

    private static String uuidArray(Set<UUID> ids) { return "{" + String.join(",",ids.stream().map(UUID::toString).toList()) + "}"; }

    private void snapshot(Access access, UUID id, long version, JsonNode document, References refs) {
        db.update("""
            INSERT INTO store_news_revisions(id,post_id,seq,document,media_ids,author)
            VALUES(?,?,?,?::jsonb,?::uuid[],?)
            """,UUID.randomUUID(),id,version,document.toString(),uuidArray(refs.media()),access.actor());
    }

    private Revision loadRevision(UUID id, UUID revision) {
        return one(db.query("SELECT id,seq,created_at,document FROM store_news_revisions WHERE post_id=? AND id=?",
            (rs,i) -> revision(rs),id,revision));
    }

    private Post changed(Access access, UUID id, String action, long next) {
        db.update("UPDATE store_news_posts SET version=?,updated_at=transaction_timestamp() WHERE id=?",next,id);
        record(access,id,action,next);
        return post(access,id);
    }

    private void record(Access access, UUID id, String action, long version) {
        audit.record(access.actor(),"STORE_NEWS_" + action,"STORE_NEWS_POST",id,"VERSION_" + version);
    }

    private Post post(Access access, UUID id) {
        return one(db.query(ADMIN + " WHERE p.store_id=? AND p.id=?", (rs,i) -> {
            JsonNode draft = json(rs,"draft"), live = json(rs,"live");
            return new Post(rs.getObject("id",UUID.class),rs.getString("slug"),rs.getString("version"),
                rs.getString("lifecycle"),rs.getObject("pin",Integer.class),rs.getBoolean("ever_published") || rs.getObject("scheduled_at") != null,
                timestamp(rs,"updated_at"),timestamp(rs,"live_at"),timestamp(rs,"pending_at"),draft,live,
                live != null && !live.equals(draft));
        },access.store(),id));
    }

    private static void renewIds(JsonNode array) {
        for (var block : array) {
            ((tools.jackson.databind.node.ObjectNode) block).put("id",UUID.randomUUID().toString());
            if ("columns".equals(block.path("type").asText())) block.path("columns").forEach(NewsService::renewIds);
        }
    }

    private static void filters(String category, int page, int limit) {
        require((category.isEmpty() || CATEGORIES.contains(category)) && page>=0 && page<=10000 && limit>=1 && limit<=30);
    }
    private static String slug(JsonNode value) { String slug=text(value,1,100); require(slug.matches(SLUG) && !slug.equals("featured") && !slug.equals("media")); return slug; }
    private static OffsetDateTime instant(JsonNode node) {
        try { return OffsetDateTime.parse(text(node,20,40)); }
        catch (java.time.format.DateTimeParseException ex) { throw invalid(); }
    }
    static <T> T one(List<T> values) { if (values.isEmpty()) throw missing(); return values.getFirst(); }
    private static <T> Page<T> page(List<T> results,int limit) {
        return new Page<>(results.subList(0,Math.min(limit,results.size())),results.size()>limit);
    }
    private static String timestamp(ResultSet rs,String field) throws SQLException {
        var ts=rs.getObject(field,OffsetDateTime.class);
        return ts==null ? null : ts.toInstant().toString();
    }
    private static JsonNode json(ResultSet rs,String field) throws SQLException {
        String value=rs.getString(field);
        return value==null ? null : JSON.readTree(value);
    }
    private static Revision revision(ResultSet rs) throws SQLException {
        return new Revision(rs.getObject("id",UUID.class),rs.getLong("seq"),timestamp(rs,"created_at"),json(rs,"document"));
    }
    private static Article article(ResultSet rs,int index) throws SQLException {
        return new Article(rs.getString("slug"),rs.getObject("pin",Integer.class),timestamp(rs,"published_at"),json(rs,"document"));
    }
    static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"NEWS_NOT_FOUND"); }
    static ResponseStatusException conflict() { return new ResponseStatusException(HttpStatus.CONFLICT,"NEWS_CONFLICT"); }
}
