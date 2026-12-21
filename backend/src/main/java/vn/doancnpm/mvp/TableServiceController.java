package vn.doancnpm.mvp;

import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/backoffice/table-service")
class TableServiceController {
    private final TableService service;

    TableServiceController(TableService service) {
        this.service=service;
    }

    @GetMapping("/tables")
    ResponseEntity<?> list(Authentication auth,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,
                           @RequestParam(required=false) String q,@RequestParam(required=false) String zone,
                           @RequestParam(required=false) String status,@RequestParam(required=false) UUID tableId) {
        return ok(service.board(auth,page,size,q,zone,status,tableId));
    }

    @GetMapping("/tables/{id}/reservations")
    ResponseEntity<?> reservations(Authentication auth,@PathVariable UUID id) {
        return ok(service.reservations(auth,id));
    }

    @PostMapping("/tables/{id}/reservations")
    ResponseEntity<?> reserve(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,
                              @RequestBody TableService.Reserve input) {
        return ok(service.reserve(auth,id,key,input));
    }

    @PostMapping("/reservations/{id}/{action:cancel|no-show}")
    ResponseEntity<?> reservationAction(Authentication auth,@PathVariable UUID id,@PathVariable String action,
                                        @RequestHeader("Idempotency-Key") String key,@RequestBody TableService.ReservationAction input) {
        return ok(service.changeReservation(auth,id,key,"no-show".equals(action),input));
    }

    @PostMapping("/tables/{id}/open")
    ResponseEntity<?> open(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,
                           @RequestBody TableService.Open input) {
        return ok(service.open(auth,id,key,input));
    }

    @GetMapping("/sessions/{id}")
    ResponseEntity<?> detail(Authentication auth,@PathVariable UUID id) {
        return ok(service.detail(auth,id));
    }

    @PutMapping("/sessions/{id}/draft")
    ResponseEntity<?> draft(Authentication auth,@PathVariable UUID id,@RequestHeader("Idempotency-Key") String key,
                           @RequestBody TableService.Draft input) {
        return ok(service.saveDraft(auth,id,key,input));
    }

    @GetMapping("/sessions/{id}/cash-quote")
    ResponseEntity<?> cashQuote(Authentication auth,@PathVariable UUID id,@RequestParam UUID billId,
                                @RequestParam String version,@RequestParam(required=false) String mode,
                                @RequestParam(required=false) String value,@RequestParam(required=false) String tender) {
        return ok(service.cashQuote(auth,id,billId,version,mode,value,tender));
    }

    @PostMapping("/sessions/{id}/{action:send|bill|reopen|collect|release|cancel}")
    ResponseEntity<?> command(Authentication auth,@PathVariable UUID id,@PathVariable String action,
                              @RequestHeader("Idempotency-Key") String key,@RequestBody TableService.Command input) {
        return ok(service.command(auth,id,key,action,input));
    }

    private static ResponseEntity<?> ok(Object result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
