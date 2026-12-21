package vn.doancnpm.resources.application;

import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.function.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.resources.domain.*;
import vn.doancnpm.resources.domain.ResourceCommand.*;
import vn.doancnpm.resources.infrastructure.ResourceStore;
import vn.doancnpm.resources.application.ResourceViews.*;
import static vn.doancnpm.resources.domain.ResourceProblem.Code.*;
import static vn.doancnpm.resources.infrastructure.ResourceStore.*;

/** User-first bounded Resources boundary. Never takes C/O/Inventory guards or calls their services. */
@Service
public class ResourceCore {
    private final ResourceStore store;private final ResourcePolicy policy;private final IdentityWriteFence identities;
    private final BusinessAudit audit;private final AuditWriter security;private final ResourceProjection projection;
    private final TransactionTemplate read,write;
    public ResourceCore(ResourceStore store,ResourcePolicy policy,IdentityWriteFence identities,BusinessAudit audit,AuditWriter security,ResourceProjection projection,PlatformTransactionManager manager){
        this.store=store;this.policy=policy;this.identities=identities;this.audit=audit;this.security=security;this.projection=projection;
        read=new TransactionTemplate(manager);read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(15);
        write=new TransactionTemplate(manager);write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);write.setTimeout(15);
    }
    public boolean operationallyActivated(){return false;}
    private void outermost(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Resources requires an outermost transaction");}
    private UUID authorize(Authentication auth,UUID scope,String capability){identities.requireCurrent(auth);UUID actor=identities.actor(auth);store.grant(actor,scope,capability);return actor;}
    private UUID authorize(Authentication auth,UUID scope,ResourceCommand c){UUID actor=authorize(auth,scope,c.operation().capability());if(c.operation()==Operation.FREEZE_RESOURCE)store.grant(actor,scope,"B2_SAFETY_FREEZE");return actor;}
    public Effect execute(Authentication auth,String key,String body){
        outermost();ResourceCommand.key(key);var command=ResourceCommand.parse(body);
        return guarded(()->{
            identities.actor(auth);UUID scope=policy.require().fixedScope();
            var previous=read.execute(s->{UUID actor=authorize(auth,scope,command);return store.replay(actor,scope,key,command);});if(previous.isPresent())return previous.get();
            for(int attempt=0;;attempt++){
                try{
                    ResourceStore.Plan prepared=null;ResourceProblem unavailable=null;
                    try{prepared=read.execute(s->{authorize(auth,scope,command);return store.prepare(command,scope);});}catch(ResourceProblem failure){unavailable=failure;}
                    final var plan=prepared;final var advisoryFailure=unavailable;
                    return write.execute(s->{
                        identities.lock(auth,plan==null?Set.of():plan.users());store.lockScope(scope);UUID actor=authorize(auth,scope,command);
                        var replay=store.replay(actor,scope,key,command);if(replay.isPresent())return replay.get();
                        if(plan==null)throw advisoryFailure;
                        if(!plan.equals(store.prepare(command,scope)))throw ResourceProblem.stale();
                        store.quota(actor,scope);UUID effect=UUID.randomUUID();Instant at=store.now();
                        var result=mutate(actor,scope,command,plan,effect);
                        Effect completed=store.complete(effect,actor,scope,key,command,result.id(),result.version(),at);
                        audit.record(actor,"B2_"+command.operation().kind(),"B2_RESOURCE_EFFECT",effect,"Internal engineering resource command");
                        store.jdbc().execute("SET CONSTRAINTS ALL IMMEDIATE");
                        authorize(auth,scope,command);finalCurrentness(command,scope);
                        return completed;
                    });
                }catch(RuntimeException failure){
                    String state=state(failure);
                    if(Set.of("40P01","40001").contains(state)){if(attempt<2)continue;throw new ResourceProblem(RETRY_REQUIRED);}
                    if(Set.of("55P03","57014").contains(state))throw new ResourceProblem(RETRY_REQUIRED);
                    if("23505".equals(state))throw ResourceProblem.stale();
                    if(Set.of("23503","23514","P0002").contains(state))throw ResourceProblem.stale();
                    if(!state.isEmpty()||failure instanceof org.springframework.dao.DataAccessException||failure instanceof TransactionException)throw new ResourceProblem(RETRY_REQUIRED);
                    throw failure;
                }
            }
        });
    }
    private record Mutation(UUID id,long version){}
    private void expected(Map<String,Object> root,long expected){if(((Number)root.get("version")).longValue()!=expected)throw ResourceProblem.stale();}
    private void staff(Map<String,Object> root){if(!"STAFF".equals(root.get("kind")))throw ResourceProblem.invalid();}
    private Mutation mutate(UUID actor,UUID scope,ResourceCommand c,ResourceStore.Plan plan,UUID effect){
        var jdbc=store.jdbc();
        if(c.operation()==Operation.REGISTER_RESOURCE){
            if(store.resources(scope).size()>=100)throw new ResourceProblem(RATE_LIMITED);
            if(!jdbc.queryForList("SELECT id FROM resources WHERE scope_id=? AND physical_ref=?",scope,c.id("physicalRef")).isEmpty())throw new ResourceProblem(SOURCE_ALREADY_POSTED);
            UUID id=UUID.randomUUID();jdbc.update("INSERT INTO resources(id,scope_id,physical_ref,kind,unit_code,units,evidence_ref) VALUES (?,?,?,?,?,?,?)",id,scope,c.id("physicalRef"),c.text("kind"),c.text("unitCode"),c.number("units"),c.id("evidenceRef"));
            return new Mutation(id,0);
        }
        if(c.operation()==Operation.PUBLISH_CALENDAR)return publishCalendar(actor,scope,c,plan,effect);
        UUID resource=c.id("resourceId");var root=store.resource(resource,scope);expected(root,c.expected());long version=c.expected()+1;
        switch(c.operation()){
            case LINK_EMPLOYEE_ACCOUNT,UNLINK_EMPLOYEE_ACCOUNT->{
                staff(root);UUID user=c.id("userId");var current=jdbc.queryForList("SELECT * FROM resource_account_links WHERE scope_id=? AND user_id=?",scope,user);
                boolean link=c.operation()==Operation.LINK_EMPLOYEE_ACCOUNT;long epoch;
                if(link){
                    var account=store.currentAccount(user);epoch=((Number)account.get("security_epoch")).longValue();
                    if(!current.isEmpty()&&"ACTIVE".equals(current.getFirst().get("state"))){
                        if(!resource.equals(current.getFirst().get("resource_id"))||Long.valueOf(epoch).equals(current.getFirst().get("issued_epoch")))throw ResourceProblem.stale();
                    }else if(store.links(resource,scope).size()>=20)throw new ResourceProblem(RATE_LIMITED);
                }else{
                    if(current.isEmpty()||!"ACTIVE".equals(current.getFirst().get("state"))||!resource.equals(current.getFirst().get("resource_id")))throw ResourceProblem.missing();
                    epoch=((Number)current.getFirst().get("issued_epoch")).longValue();
                }
                String status=link?"ACTIVE":"REVOKED";UUID event=UUID.randomUUID();
                jdbc.update("INSERT INTO resource_link_events(id,resource_id,scope_id,user_id,issued_epoch,state,evidence_ref,version,effect_id) VALUES (?,?,?,?,?,?,?,?,?)",event,resource,scope,user,epoch,status,c.id("evidenceRef"),version,effect);
                if(current.isEmpty())jdbc.update("INSERT INTO resource_account_links(scope_id,user_id,resource_id,issued_epoch,state,event_id) VALUES (?,?,?,?,?,?)",scope,user,resource,epoch,status,event);
                else jdbc.update("UPDATE resource_account_links SET resource_id=?,issued_epoch=?,state=?,event_id=?,version=version+1 WHERE scope_id=? AND user_id=?",resource,epoch,status,event,scope,user);
                jdbc.update("UPDATE resources SET version=version+1 WHERE id=? AND scope_id=?",resource,scope);
            }
            case PUBLISH_QUALIFICATIONS->{
                staff(root);store.requireAccounts(resource,scope);checkQualificationOccupancy(resource,scope,c.qualifications());
                UUID publication=UUID.randomUUID();
                jdbc.update("INSERT INTO resource_qualification_versions(id,resource_id,scope_id,version,entry_count,publisher_id,effect_id) VALUES (?,?,?,?,?,?,?)",publication,resource,scope,version,c.qualifications().size(),actor,effect);
                for(var q:c.qualifications())jdbc.update("INSERT INTO resource_qualification_entries VALUES (?,?,?,?,?,?,?,?)",publication,resource,scope,q.skillRef(),q.level(),q.evidenceRef(),ts(q.validFrom()),ts(q.validUntil()));
                jdbc.update("UPDATE resources SET version=version+1,qualification_version_id=? WHERE id=? AND scope_id=?",publication,resource,scope);
            }
            case FREEZE_RESOURCE->{
                if(Boolean.TRUE.equals(root.get("frozen")))throw ResourceProblem.stale();
                jdbc.update("UPDATE resources SET version=version+1,frozen=true WHERE id=? AND scope_id=?",resource,scope);
                jdbc.update("INSERT INTO resource_incidents VALUES (?,?,?,'SAFETY_FREEZE',?,?,?)",UUID.randomUUID(),resource,scope,c.id("evidenceRef"),version,effect);
            }
            default->throw new IllegalStateException("Unsupported resource operation");
        }
        return new Mutation(resource,version);
    }
    private Mutation publishCalendar(UUID actor,UUID scope,ResourceCommand c,ResourceStore.Plan plan,UUID effect){
        var jdbc=store.jdbc();UUID calendar=c.id("calendarId"),resource=c.id("resourceId");
        var rows=jdbc.queryForList("SELECT * FROM resource_calendars WHERE id=? AND scope_id=?",calendar,scope);
        if(rows.isEmpty()){
            if(c.expected()!=0||c.id("baseVersionId")!=null)throw ResourceProblem.stale();
            if(!jdbc.queryForList("SELECT id FROM resource_calendars WHERE scope_id=? AND kind=? AND resource_id IS NOT DISTINCT FROM ?",scope,c.text("kind"),resource).isEmpty())throw ResourceProblem.stale();
        }else{
            var root=rows.getFirst();expected(root,c.expected());
            if(!Objects.equals(resource,root.get("resource_id"))||!c.text("kind").equals(root.get("kind")))throw ResourceProblem.stale();
        }
        int units=1;
        if(resource!=null){
            var r=store.resource(resource,scope);String needed=localKind((String)r.get("kind"));
            if(!needed.equals(c.text("kind")))throw ResourceProblem.invalid();if(Boolean.TRUE.equals(r.get("frozen")))throw new ResourceProblem(ALLOCATION_CONFLICT);
            if("STAFF".equals(r.get("kind")))store.requireAccounts(resource,scope);units=((Number)r.get("units")).intValue();
        }
        for(var s:c.segments())if(s.units()>units)throw ResourceProblem.invalid();
        Instant from=c.time("effectiveFrom"),until=c.time("effectiveUntil");List<ResourceCommand.Segment> base=List.of();
        if(c.id("baseVersionId")!=null){
            if(rows.isEmpty()||!c.id("baseVersionId").equals(rows.getFirst().get("active_version_id")))throw ResourceProblem.stale();
            var prior=store.one("SELECT * FROM resource_calendar_versions WHERE id=? AND calendar_id=? AND scope_id=?",c.id("baseVersionId"),calendar,scope);
            from=time(prior.get("effective_from"));until=time(prior.get("effective_until"));
            if(c.time("effectiveFrom").isBefore(from)||c.time("effectiveUntil").isAfter(until))throw ResourceProblem.invalid();
            base=store.segments("resource_calendar_resolved",c.id("baseVersionId"));
        }
        var resolved=CalendarMath.resolve(from,until,c.segments(),c.time("effectiveFrom"),c.time("effectiveUntil"),base);
        for(UUID id:plan.resources())checkCalendarOccupancy(id,scope,from,until,resolved,resource==null);
        if(rows.isEmpty())jdbc.update("INSERT INTO resource_calendars(id,scope_id,resource_id,kind) VALUES (?,?,?,?)",calendar,scope,resource,c.text("kind"));
        UUID publication=UUID.randomUUID();long version=c.expected()+1;
        jdbc.update("INSERT INTO resource_calendar_versions(id,calendar_id,scope_id,version,publisher_id,timezone,coverage_from,coverage_until,effective_from,effective_until,raw_count,resolved_count,base_version_id,effect_id) VALUES (?,?,?,?,?,'Asia/Ho_Chi_Minh',?,?,?,?,?,?,?,?)",publication,calendar,scope,version,actor,ts(c.time("effectiveFrom")),ts(c.time("effectiveUntil")),ts(from),ts(until),c.segments().size(),resolved.size(),c.id("baseVersionId"),effect);
        insertSegments("resource_calendar_segments",publication,c.segments());insertSegments("resource_calendar_resolved",publication,resolved);
        jdbc.update("UPDATE resource_calendars SET version=version+1,active_version_id=? WHERE id=? AND scope_id=?",publication,calendar,scope);
        return new Mutation(calendar,version);
    }
    private void insertSegments(String table,UUID publication,List<ResourceCommand.Segment> segments){
        int number=0;for(var s:segments)store.jdbc().update("INSERT INTO "+table+" VALUES (?,?,?,?,?,?,?)",publication,++number,ts(s.start()),ts(s.end()),s.units(),s.kind(),s.evidenceRef());
    }
    public static String localKind(String kind){return kind.equals("STAFF")?"STAFF_SHIFT":kind.equals("STORAGE")?"STORAGE":"EQUIPMENT";}
    private ResourceStore.Occupancy occupancy(UUID resource,UUID scope,Instant from,Instant until){
        var occupied=store.occupancy(resource,scope,from,until);if(occupied==null)throw new ResourceProblem(SOURCE_UNAVAILABLE);return occupied;
    }
    private void checkCalendarOccupancy(UUID resource,UUID scope,Instant from,Instant until,List<ResourceCommand.Segment> candidate,boolean global){
        for(var occupied:occupancy(resource,scope,from,until).segments()){
            var points=new ArrayList<>(CalendarMath.boundaries(occupied.start(),occupied.end(),List.of(candidate),false));
            for(int i=0;i<points.size()-1;i++){
                var s=CalendarMath.at(candidate,points.get(i),points.get(i+1));
                if(s==null||s.units()<(global?1:occupied.units()))throw new ResourceProblem(ALLOCATION_CONFLICT);
            }
        }
    }
    private void checkQualificationOccupancy(UUID resource,UUID scope,List<ResourceCommand.Qualification> entries){
        var current=store.jdbc().queryForList("SELECT v.* FROM resource_occupancy_current c JOIN resource_occupancy_versions v ON v.id=c.version_id WHERE c.resource_id=? AND c.scope_id=?",resource,scope);
        if(current.isEmpty())throw new ResourceProblem(SOURCE_UNAVAILABLE);var certificate=current.getFirst();
        var active=store.calendar(scope,"STAFF_SHIFT",resource);
        if(active!=null&&(time(certificate.get("effective_from")).isAfter(time(active.publication().get("effective_from")))
            ||time(certificate.get("effective_until")).isBefore(time(active.publication().get("effective_until")))))throw new ResourceProblem(SOURCE_UNAVAILABLE);
        for(var occupied:store.segments("resource_occupancy_segments",(UUID)certificate.get("id")))
            if(entries.stream().noneMatch(q->!q.validFrom().isAfter(occupied.start())&&!q.validUntil().isBefore(occupied.end())))throw new ResourceProblem(ALLOCATION_CONFLICT);
    }
    private void finalCurrentness(ResourceCommand c,UUID scope){
        if(c.operation()==Operation.LINK_EMPLOYEE_ACCOUNT)store.currentAccount(c.id("userId"));
        if(c.operation()==Operation.PUBLISH_QUALIFICATIONS){
            store.requireAccounts(c.id("resourceId"),scope);Instant at=store.now();
            if(c.qualifications().stream().anyMatch(q->!q.validUntil().isAfter(at)))throw new ResourceProblem(SOURCE_UNAVAILABLE);
        }
        if(c.operation()==Operation.PUBLISH_CALENDAR){
            if(!c.time("effectiveUntil").isAfter(store.now()))throw new ResourceProblem(SOURCE_UNAVAILABLE);
            if(c.id("resourceId")!=null&&"STAFF".equals(store.resource(c.id("resourceId"),scope).get("kind")))store.requireAccounts(c.id("resourceId"),scope);
        }
    }
    /** Trusted caller owns one outermost RR via this callback; all session reads share its first clock and snapshot. */
    public <T>T withReadSnapshot(Function<ReadSession,T> work){
        outermost();return guarded(()->{UUID scope=policy.require().fixedScope();return read.execute(s->{
            var session=new ReadSession(scope,store.now());try{return work.apply(session);}finally{session.open=false;}
        });});
    }
    public final class ReadSession {
        private final UUID scope;private final Instant at;private final Thread owner=Thread.currentThread();private boolean open=true;
        private ReadSession(UUID scope,Instant at){this.scope=scope;this.at=at;}
        private void check(){if(!open||Thread.currentThread()!=owner||!TransactionSynchronizationManager.isActualTransactionActive()
            ||!TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))throw new IllegalStateException("Resource read session escaped its RR transaction");}
        public Availability availability(Authentication auth,String body){check();authorize(auth,scope,"B2_AVAILABILITY_READ");return projection.read(scope,at,ResourceCommand.ReadRequest.parse(body));}
        public Envelope effect(Authentication auth,UUID id){
            check();if(id==null)throw ResourceProblem.invalid();authorize(auth,scope,"B2_AVAILABILITY_READ");var effect=store.effect(id,scope);String state,currentVersion;
            if(effect.kind().equals("CALENDAR_PUBLISHED")){
                var root=store.one("SELECT * FROM resource_calendars WHERE id=? AND scope_id=?",effect.resourceId(),scope);
                currentVersion=root.get("version").toString();
                state=effect.resultVersion().equals(root.get("version").toString())?"CURRENT_AS_OF":"STALE";
                if(root.get("resource_id")!=null&&Boolean.TRUE.equals(store.resource((UUID)root.get("resource_id"),scope).get("frozen")))state="FROZEN";
            }else{
                var root=store.resource(effect.resourceId(),scope);
                currentVersion=root.get("version").toString();
                state=Boolean.TRUE.equals(root.get("frozen"))?"FROZEN":!effect.resultVersion().equals(root.get("version").toString())?"STALE":"CURRENT_AS_OF";
                if(state.equals("CURRENT_AS_OF")&&"STAFF".equals(root.get("kind"))){String identity=store.accountState(effect.resourceId(),scope);if(!identity.equals("CURRENT"))state=identity.equals("UNKNOWN")?"UNKNOWN":"STALE";}
            }
            return new Envelope(effect,new Observation(at,state,currentVersion));
        }
    }
    public Availability readResourceAvailability(Authentication auth,String body){ResourceCommand.ReadRequest.parse(body);return withReadSnapshot(s->s.availability(auth,body));}
    public Envelope readEffect(Authentication auth,UUID id){return withReadSnapshot(s->s.effect(auth,id));}
    private <T>T guarded(Supplier<T> work){
        try{return work.get();}catch(AccessDeniedException e){security.security(null,"B2_RESOURCE_DENIED","DENIED");throw new ResourceProblem(FORBIDDEN);}
        catch(ResourceProblem e){if(e.code()==FORBIDDEN||e.code()==NOT_FOUND)security.security(null,"B2_RESOURCE_DENIED","DENIED");throw e;}
        catch(org.springframework.dao.DataAccessException|TransactionException e){throw new ResourceProblem(RETRY_REQUIRED);}
    }
    private static String state(Throwable e){for(Throwable c=e;c!=null;c=c.getCause())if(c instanceof SQLException sql)return sql.getSQLState()==null?"":sql.getSQLState();return "";}
}
