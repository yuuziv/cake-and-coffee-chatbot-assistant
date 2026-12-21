package vn.doancnpm.audit;

import java.time.LocalDate;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/audit/events")
public class AuditHistoryController {
    private final AuditHistory history;
    public AuditHistoryController(AuditHistory history) { this.history = history; }
    @GetMapping
    public ResponseEntity<AuditHistory.Page> events(@RequestParam MultiValueMap<String,String> params, Authentication auth) {
        if (!Set.of("domain", "from", "through", "after", "limit").containsAll(params.keySet())
            || params.values().stream().anyMatch(v -> v.size() != 1)) throw invalid();
        try {
            String after = params.getFirst("after"), limit = params.getFirst("limit");
            if (after != null && !after.matches("0|[1-9][0-9]{0,18}")
                || limit != null && !limit.matches("[1-9][0-9]{0,2}")) throw invalid();
            var query = new AuditHistory.Query(params.getFirst("domain"), LocalDate.parse(required(params, "from")),
                LocalDate.parse(required(params, "through")), after == null ? 0 : Long.parseLong(after),
                limit == null ? 50 : Integer.parseInt(limit));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.read(auth, query));
        } catch (java.time.DateTimeException | IllegalArgumentException invalid) { throw invalid(); }
    }
    private static String required(MultiValueMap<String,String> p, String field) {
        String value = p.getFirst(field); if (value == null) throw invalid(); return value;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid audit query"); }

    @RestControllerAdvice(assignableTypes = AuditHistoryController.class)
    static class Errors {
        @ExceptionHandler(IllegalArgumentException.class)
        ResponseEntity<Map<String,String>> invalidInput() { return error(400, "INVALID_REQUEST"); }
        @ExceptionHandler(AccessDeniedException.class)
        ResponseEntity<Map<String,String>> denied() { return error(403, "FORBIDDEN"); }
        @ExceptionHandler(Exception.class)
        ResponseEntity<Map<String,String>> unexpected() { return error(500, "INTERNAL_ERROR"); }
        private ResponseEntity<Map<String,String>> error(int status, String code) {
            return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(Map.of("code", code));
        }
    }
}
