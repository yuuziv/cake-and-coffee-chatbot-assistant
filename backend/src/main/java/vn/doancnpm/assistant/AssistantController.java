package vn.doancnpm.assistant;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import vn.doancnpm.identity.security.LoginRateLimiter;
@RestController @RequestMapping("/api/v1/assistant")
public class AssistantController {
    private final OllamaAssistant assistant;private final AssistantAuthorization auth;private final AssistantRateLimit limit;private final ConversationMemory memory;private final ConversationOrchestrator orchestrator;
    public AssistantController(OllamaAssistant assistant,AssistantAuthorization auth,AssistantRateLimit limit,ConversationMemory memory,ConversationOrchestrator orchestrator){this.assistant=assistant;this.auth=auth;this.limit=limit;this.memory=memory;this.orchestrator=orchestrator;}
    @GetMapping("/conversations/current") public ResponseEntity<?> current(HttpServletRequest request,Authentication authentication){return read(null,request,authentication);}
    @GetMapping("/conversations/{id}") public ResponseEntity<?> one(@PathVariable UUID id,HttpServletRequest request,Authentication authentication){return read(id,request,authentication);}
    private ResponseEntity<?> read(UUID id,HttpServletRequest request,Authentication authentication){
        var session=request.getSession(false);
        if(session==null){auth.resolve(null,authentication);if(!assistant.enabled())return error(503,"ASSISTANT_DISABLED");return id==null?ok(ConversationMemory.View.empty()):error(404,"NOT_FOUND");}
        synchronized(session){var scope=auth.resolve(session,authentication);if(!assistant.enabled())return error(503,"ASSISTANT_DISABLED");return ok(memory.current(scope.key(),id));}
    }
    @PostMapping(value="/chat",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> chat(@RequestBody byte[] body,HttpServletRequest request,Authentication authentication){
        var session=request.getSession(false);var scope=auth.resolve(session,authentication);
        if(scope==null)return error(403,"FORBIDDEN");
        Input input;try{input=input(body);}catch(RuntimeException invalid){return error(400,"INVALID_REQUEST");}
        if(!assistant.enabled())return error(503,"ASSISTANT_DISABLED");
        if(!limit.acquire(scope.rateKey(),LoginRateLimiter.key("ip:"+request.getRemoteAddr())))return error(429,"ASSISTANT_RATE_LIMITED");
        return ok(orchestrator.chat(session,authentication,scope,input,request));
    }
    @DeleteMapping("/conversations/{id}") public ResponseEntity<?> delete(@PathVariable UUID id,HttpServletRequest request,Authentication authentication){
        var session=request.getSession(false);
        if(session==null){auth.resolve(null,authentication);return error(404,"NOT_FOUND");}
        synchronized(session){var scope=auth.resolve(session,authentication);memory.delete(scope.key(),id);return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();}
    }
    public record Input(UUID conversationId,long revision,String message){@Override public String toString(){return "Input[redacted]";}}
    static Input input(byte[] body){
        if(body.length>8192)throw new IllegalArgumentException("Invalid request");
        var node=OllamaAssistant.JSON.readTree(body);var message=node.path("message");var id=node.path("conversationId");var rev=node.path("revision");
        if(!node.isObject()||node.size()!=3||!message.isTextual()||message.asText().isBlank()||message.asText().length()>1000||!ContextBuilder.safeText(message.asText())||
            !(id.isNull()||id.isTextual())||!rev.isIntegralNumber()||!rev.canConvertToLong()||rev.asLong()<0||rev.asLong()>9007199254740991L)throw new IllegalArgumentException("Invalid request");
        UUID conversation=null;
        if(id.isTextual()){conversation=UUID.fromString(id.asText());if(!conversation.toString().equals(id.asText()))throw new IllegalArgumentException("Invalid id");}
        if(conversation==null&&rev.asLong()!=0)throw new IllegalArgumentException("Invalid revision");
        return new Input(conversation,rev.asLong(),message.asText().strip());
    }
    private static ResponseEntity<ConversationMemory.View> ok(ConversationMemory.View view){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);}
    public record Error(String code){}
    static ResponseEntity<Error> error(int status,String code){var result=ResponseEntity.status(status).cacheControl(CacheControl.noStore());if(status==429)result.header("Retry-After",code.equals("ASSISTANT_BUSY")?"3":"60");return result.body(new Error(code));}
}
