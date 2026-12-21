package vn.doancnpm.mvp;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import vn.doancnpm.catalog.application.CatalogProblem;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/backoffice/copilot")
class InternalCopilotController {
    private final InternalCopilot service;
    InternalCopilotController(InternalCopilot service){this.service=service;}

    @GetMapping
    ResponseEntity<?> current(Authentication auth,HttpServletRequest request){return ok(service.current(auth,request.getSession(false)));}
    @GetMapping("/connection")
    ResponseEntity<?> connection(Authentication auth,HttpServletRequest request){return ok(Map.of("state",service.connection(auth,request.getSession(false))));}
    @PostMapping(value="/chat",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> chat(Authentication auth,HttpServletRequest request,@RequestBody byte[] body){
        return ok(service.chat(auth,request.getSession(false),request.getRemoteAddr(),body));
    }
    @PostMapping(value="/action",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> action(Authentication auth,HttpServletRequest request,@RequestBody byte[] body){
        return ok(service.consume(auth,request.getSession(false),body));
    }
    @PostMapping(value="/cancel",consumes=MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> cancel(Authentication auth,HttpServletRequest request,@RequestBody byte[] body){
        service.cancel(auth,request.getSession(false),body);return empty();
    }
    @DeleteMapping
    ResponseEntity<?> clear(Authentication auth,HttpServletRequest request){service.clear(auth,request.getSession(false));return empty();}
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> error(ResponseStatusException e){
        return ResponseEntity.status(e.getStatusCode()).cacheControl(CacheControl.noStore()).body(Map.of("code",e.getReason()==null?"COPILOT_INVALID":e.getReason()));
    }
    @ExceptionHandler(CatalogProblem.class)
    ResponseEntity<?> hiddenProduct(){
        return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).body(Map.of("code","COPILOT_TARGET_UNAVAILABLE"));
    }
    private ResponseEntity<?> ok(Object value){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);}
    private ResponseEntity<?> empty(){return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();}
}
