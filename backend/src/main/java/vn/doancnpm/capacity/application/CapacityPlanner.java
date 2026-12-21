package vn.doancnpm.capacity.application;

import java.time.Instant;
import java.util.*;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.capacity.domain.*;
import vn.doancnpm.capacity.infrastructure.PlannerSnapshot;
import vn.doancnpm.cart.domain.CartSelection;
import static vn.doancnpm.capacity.domain.PlannerModel.*;

/** Internal provisional observation. No controller, effect, hold, Order, Payment or activation path. */
@Service
public class CapacityPlanner {
    public record Request(UUID cartId,long expectedCartVersion,Instant horizonFrom,Instant horizonUntil,List<Window> windows) {
        public Request {
            if(cartId==null||expectedCartVersion<0)throw new PlannerProblem(PlannerProblem.Code.INVALID_INPUT);
            try{interval(horizonFrom,horizonUntil);windows=bounded(windows,48);if(windows.isEmpty())throw PlannerProblem.evidence();unique(windows);
                if(windows.stream().anyMatch(w->w.start().isBefore(horizonFrom)||w.end().isAfter(horizonUntil)))throw PlannerProblem.evidence();
            }catch(PlannerProblem invalid){throw new PlannerProblem(PlannerProblem.Code.INVALID_INPUT);}
        }
    }
    public record Result(String contractVersion,Status status,Instant asOf,String cartVersion,boolean catalogChanged,
                         String snapshotFingerprint,String revisionDigest,List<Window> candidates,int searchSteps,boolean resourcesReserved) {
        public Result {candidates=List.copyOf(candidates);if(resourcesReserved)throw new IllegalArgumentException("Planner never reserves");}
    }
    private final PlannerSnapshot snapshots;
    private final TransactionTemplate read;
    private final BoundedPlanner engine=new BoundedPlanner();
    public CapacityPlanner(PlannerSnapshot snapshots,PlatformTransactionManager manager){
        this.snapshots=snapshots;read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);
    }
    public boolean operationallyActivated(){return false;}
    public Result search(Authentication auth,Request request){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Planner requires an outermost transaction");
        if(request==null)throw new PlannerProblem(PlannerProblem.Code.INVALID_INPUT);
        PlannerSnapshot.Captured captured;
        try{captured=read.execute(s->snapshots.capture(auth,request));}
        catch(TransactionException|org.springframework.dao.DataAccessException unavailable){
            // No DB snapshot exists: report unavailable without inventing an asOf or revision.
            return new Result("1",Status.DATA_UNAVAILABLE,null,null,false,null,null,List.of(),0,false);
        }
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Scheduling must run outside the read transaction");
        if(captured.status()!=null)return render(captured,captured.status(),List.of(),0);
        var result=engine.search(captured.input(),request.windows());
        return render(captured,result.status(),result.window()==null?List.of():List.of(result.window()),result.steps());
    }
    private Result render(PlannerSnapshot.Captured c,Status status,List<Window> windows,int steps){
        return new Result("1",status,c.asOf(),c.cartVersion(),c.catalogChanged(),CartSelection.hash(c.snapshot()),c.revisionDigest(),windows,steps,false);
    }
}
