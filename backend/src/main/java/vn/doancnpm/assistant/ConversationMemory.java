package vn.doancnpm.assistant;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import vn.doancnpm.identity.application.SessionLoginListener;
/** Single-node, transient, bounded store. No DB or browser persistence. */
@Component
public class ConversationMemory implements SessionLoginListener {
    private static final String BINDING=ConversationMemory.class.getName()+".binding";
    static final int MAX_CONVERSATIONS=256,MAX_TURNS=8;
    private final Map<String,State> states=new HashMap<>();
    private final Clock clock;
    private final ScheduledExecutorService cleaner;
    public ConversationMemory(){this(Clock.systemUTC(),true);}
    ConversationMemory(Clock clock){this(clock,false);}
    private ConversationMemory(Clock clock,boolean clean){
        this.clock=clock;cleaner=clean?Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"assistant-memory-expiry");t.setDaemon(true);return t;}):null;
        if(cleaner!=null)cleaner.scheduleAtFixedRate(this::expire,1,1,TimeUnit.MINUTES);
    }
    @PreDestroy public synchronized void shutdown(){if(cleaner!=null)cleaner.shutdownNow();states.clear();}
    public record Turn(String question,String answer){@Override public String toString(){return "Turn[redacted]";}}
    public record View(UUID conversationId,long revision,boolean busy,List<Turn> turns,OrderDraftService.Preview cartPreview,CartConversation.Preview cartChange){
        public View(UUID conversationId,long revision,boolean busy,List<Turn> turns){this(conversationId,revision,busy,turns,null,null);}
        static View empty(){return new View(null,0,false,List.of());}
        @Override public String toString(){return "ConversationView[redacted]";}
    }
    record Lease(String scope,UUID id,UUID token,List<Turn> history,CatalogRequest catalogState,OrderDraftService.Pending orderPending,RecommendationService.State recommendations){@Override public String toString(){return "Lease[redacted]";}}
    private static final class State {
        final UUID id=UUID.randomUUID();final ArrayDeque<Turn> turns=new ArrayDeque<>();
        long revision;UUID active;Instant touched;CatalogRequest catalogState;OrderDraftService.Pending orderPending;RecommendationService.State recommendations;
        State(Instant now){touched=now;}
        View view(){return new View(id,revision,active!=null,List.copyOf(turns));}
    }
    synchronized void expire(){Instant cutoff=clock.instant().minus(Duration.ofMinutes(30));states.values().removeIf(s->!s.touched.isAfter(cutoff));}
    synchronized View current(String scope,UUID id){
        expire();State s=states.get(scope);
        if(id!=null&&(s==null||!id.equals(s.id)))throw fail(404,"NOT_FOUND");
        if(s==null)return View.empty();s.touched=clock.instant();return s.view();
    }
    synchronized Lease begin(String scope,UUID id,long revision){
        expire();State s=states.get(scope);
        if(s==null){
            if(id!=null||revision!=0)throw fail(409,"ASSISTANT_STALE");
            if(states.size()>=MAX_CONVERSATIONS)throw fail(429,"ASSISTANT_BUSY");
            s=new State(clock.instant());states.put(scope,s);
        }else if(!s.id.equals(id)||s.revision!=revision)throw fail(409,"ASSISTANT_STALE");
        if(s.active!=null)throw fail(429,"ASSISTANT_BUSY");
        s.active=UUID.randomUUID();s.touched=clock.instant();return new Lease(scope,s.id,s.active,List.copyOf(s.turns),s.catalogState,s.orderPending,s.recommendations);
    }
    synchronized View complete(Lease lease,String question,String answer){
        return complete(lease,question,answer,lease.catalogState());
    }
    synchronized View complete(Lease lease,String question,String answer,CatalogRequest catalogState){
        return complete(lease,question,answer,catalogState,null,null);
    }
    synchronized View complete(Lease lease,String question,String answer,CatalogRequest catalogState,
            OrderDraftService.Pending pending,OrderDraftService.Preview preview){
        return complete(lease,question,answer,catalogState,pending,preview,null);
    }
    synchronized View complete(Lease lease,String question,String answer,CatalogRequest catalogState,
            OrderDraftService.Pending pending,OrderDraftService.Preview preview,CartConversation.Preview cartChange){
        return complete(lease,question,answer,catalogState,pending,preview,cartChange,lease.recommendations());
    }
    synchronized View complete(Lease lease,String question,String answer,CatalogRequest catalogState,
            OrderDraftService.Pending pending,OrderDraftService.Preview preview,CartConversation.Preview cartChange,
            RecommendationService.State recommendations){
        expire();State s=states.get(lease.scope());
        if(!matches(s,lease))throw fail(409,"ASSISTANT_STALE");
        s.turns.addLast(new Turn(question,answer));while(s.turns.size()>MAX_TURNS)s.turns.removeFirst();
        s.catalogState=catalogState;s.orderPending=pending;s.recommendations=recommendations;
        s.revision++;s.active=null;s.touched=clock.instant();
        // Actionable preview only in the successful POST response.
        return new View(s.id,s.revision,false,List.copyOf(s.turns),preview,cartChange);
    }
    synchronized void abort(Lease lease){State s=states.get(lease.scope());if(matches(s,lease)){s.active=null;s.touched=clock.instant();}}
    synchronized void delete(String scope,UUID id){expire();State s=states.get(scope);if(s==null||!s.id.equals(id))throw fail(404,"NOT_FOUND");states.remove(scope);}
    private synchronized void remove(String scope){states.remove(scope);}
    private static boolean matches(State s,Lease l){return s!=null&&s.id.equals(l.id())&&l.token().equals(s.active);}
    private static OllamaAssistant.Failure fail(int status,String code){return new OllamaAssistant.Failure(status,code);}
    void bind(HttpSession session,String scope){
        Object old=session.getAttribute(BINDING);
        if(old instanceof Binding binding&&binding.scope.equals(scope))return;
        session.setAttribute(BINDING,new Binding(scope));
    }
    @Override public void authenticated(HttpSession session,Authentication authentication,boolean replacingIdentity){session.removeAttribute(BINDING);}
    private final class Binding implements HttpSessionBindingListener {
        final String scope;Binding(String scope){this.scope=scope;}
        @Override public void valueUnbound(HttpSessionBindingEvent event){remove(scope);}
    }
}
