package vn.doancnpm.mvp;

import java.time.*;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class TableBookingController {
    private final TableBookingService service;
    TableBookingController(TableBookingService service){this.service=service;}
    record Version(String version){}
    @GetMapping("/backoffice/table-bookings")
    ResponseEntity<?> board(Authentication auth,@RequestParam LocalDate date){return ok(service.board(auth,date));}
    @PostMapping("/backoffice/table-bookings/{id}/{action:confirm|decline|complete|no_show}")
    ResponseEntity<?> transition(Authentication auth,@PathVariable UUID id,@PathVariable String action,
                                 @RequestHeader("Idempotency-Key") String key,@RequestBody Version input){
        return ok(service.transition(auth,id,action.toUpperCase(Locale.ROOT),input.version(),key));
    }
    @PutMapping("/backoffice/table-bookings/settings")
    ResponseEntity<?> configure(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody TableBookingService.Settings input){
        return ok(service.configure(auth,input,key));
    }
    @PutMapping("/backoffice/table-bookings/tables")
    ResponseEntity<?> table(Authentication auth,@RequestHeader("Idempotency-Key") String key,@RequestBody TableBookingService.TableChange input){
        return ok(service.saveTable(auth,input,key));
    }
    private static ResponseEntity<?> ok(Object value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
}
