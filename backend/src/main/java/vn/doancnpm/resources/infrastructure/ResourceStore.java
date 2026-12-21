package vn.doancnpm.resources.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.doancnpm.resources.application.ResourcePolicy;
import vn.doancnpm.resources.application.ResourceViews.Effect;
import vn.doancnpm.resources.domain.*;
import vn.doancnpm.resources.domain.ResourceCommand.Segment;
import static vn.doancnpm.resources.domain.ResourceProblem.Code.*;

/** Closed scope SQL. All actual writers fence their finite User set before this module's guard. */
@Repository
public class ResourceStore {
    public record Plan(Set<UUID> resources,Set<UUID> users){
        public Plan{resources=Set.copyOf(resources);users=Set.copyOf(users);}
        @Override public String toString(){return "ResourcePlan[restricted]";}
    }
    public record Calendar(Map<String,Object> root,Map<String,Object> publication,List<Segment> segments){}
    public record Occupancy(Map<String,Object> publication,List<Segment> segments){}
    private final JdbcTemplate jdbc;private final ResourcePolicy policy;
    public ResourceStore(JdbcTemplate jdbc,ResourcePolicy policy){this.jdbc=jdbc;this.policy=policy;}
    public JdbcTemplate jdbc(){return jdbc;}
    public static Timestamp ts(Instant value){return value==null?null:Timestamp.from(value);}
    public static Instant time(Object value){return value==null?null:((Timestamp)value).toInstant();}
    public Instant now(){return jdbc.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
    public Map<String,Object> one(String sql,Object... args){var values=jdbc.queryForList(sql,args);if(values.isEmpty())throw ResourceProblem.missing();return values.getFirst();}
    public Map<String,Object> resource(UUID id,UUID scope){return one("SELECT * FROM resources WHERE id=? AND scope_id=?",id,scope);}
    public List<Map<String,Object>> resources(UUID scope){
        var values=jdbc.queryForList("SELECT * FROM resources WHERE scope_id=? ORDER BY id LIMIT 101",scope);
        if(values.size()>100)throw new ResourceProblem(RATE_LIMITED);return values;
    }
    public List<Map<String,Object>> links(UUID resource,UUID scope){
        var values=jdbc.queryForList("SELECT * FROM resource_account_links WHERE resource_id=? AND scope_id=? AND state='ACTIVE' ORDER BY user_id LIMIT 21",resource,scope);
        if(values.size()>20)throw new ResourceProblem(RATE_LIMITED);return values;
    }
    public Plan prepare(ResourceCommand c,UUID scope){
        var ids=new HashSet<UUID>();var users=new HashSet<UUID>();
        if(c.operation()==ResourceCommand.Operation.REGISTER_RESOURCE)return new Plan(ids,users);
        if(c.operation()==ResourceCommand.Operation.PUBLISH_CALENDAR&&c.id("resourceId")==null)for(var r:resources(scope))ids.add((UUID)r.get("id"));
        else {resource(c.id("resourceId"),scope);ids.add(c.id("resourceId"));}
        for(UUID id:ids)for(var link:links(id,scope))users.add((UUID)link.get("user_id"));
        if(c.id("userId")!=null)users.add(c.id("userId"));
        return new Plan(ids,users);
    }
    public void lockScope(UUID scope){if(jdbc.queryForList("SELECT id FROM resource_scopes WHERE id=? FOR UPDATE",scope).isEmpty())throw new ResourceProblem(CONFIGURATION_UNAVAILABLE);}
    public void grant(UUID actor,UUID scope,String capability){
        if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM resource_grants g JOIN users u ON u.id=g.subject_id WHERE g.subject_id=? AND g.scope_id=? AND g.capability=? AND u.status='ACTIVE' AND u.security_epoch=g.issued_epoch AND g.revoked_at IS NULL AND g.created_at<=clock_timestamp() AND g.valid_until>clock_timestamp())",Boolean.class,actor,scope,capability)))throw new ResourceProblem(FORBIDDEN);
    }
    public Map<String,Object> currentAccount(UUID user){
        var r=one("SELECT status,security_epoch,email_verified_at FROM users WHERE id=?",user);
        if(!"ACTIVE".equals(r.get("status"))||r.get("email_verified_at")==null)throw new ResourceProblem(FORBIDDEN);return r;
    }
    public String accountState(UUID resource,UUID scope){
        var rows=links(resource,scope);if(rows.isEmpty())return "UNKNOWN";
        for(var l:rows){
            var u=one("SELECT status,security_epoch,email_verified_at FROM users WHERE id=?",l.get("user_id"));
            if(!"ACTIVE".equals(u.get("status"))||!u.get("security_epoch").equals(l.get("issued_epoch"))||u.get("email_verified_at")==null)return "INELIGIBLE";
        }
        return "CURRENT";
    }
    public void requireAccounts(UUID resource,UUID scope){if(!accountState(resource,scope).equals("CURRENT"))throw new ResourceProblem(FORBIDDEN);}
    public void quota(UUID actor,UUID scope){
        var counts=jdbc.queryForMap("SELECT count(*) total,count(*) FILTER(WHERE completed_at>clock_timestamp()-interval '1 minute') recent FROM resource_effects WHERE actor_id=? AND scope_id=?",actor,scope);
        if(((Number)counts.get("total")).longValue()>=1000||((Number)counts.get("recent")).longValue()>=30)throw new ResourceProblem(RATE_LIMITED);
    }
    private String keyDomain(UUID actor,UUID scope,String kind){return "b2:resource:key:v1:"+actor+":"+scope+":"+kind;}
    public Optional<Effect> replay(UUID actor,UUID scope,String key,ResourceCommand c){
        String domain=keyDomain(actor,scope,c.operation().kind());
        var values=jdbc.queryForList("SELECT * FROM resource_command_receipts WHERE actor_id=? AND scope_id=? AND operation=? AND key_mac=?",actor,scope,c.operation().kind(),policy.mac(domain,key));
        if(values.isEmpty())return Optional.empty();var row=values.getFirst();
        if(!policy.mac(domain+":check",key).equals(row.get("key_check_mac"))||!policy.mac("b2:resource:request:v1",c.canonical()).equals(row.get("request_mac"))||!policy.mac("b2:resource:body-check:v1",c.canonical()).equals(row.get("body_mac")))throw new ResourceProblem(IDEMPOTENCY_CONFLICT);
        return Optional.of(effect((UUID)row.get("effect_id"),scope));
    }
    public Effect effect(UUID id,UUID scope){var r=one("SELECT * FROM resource_effects WHERE id=? AND scope_id=?",id,scope);return new Effect("1",id,(String)r.get("kind"),(UUID)(r.get("resource_id")==null?r.get("calendar_id"):r.get("resource_id")),r.get("result_version").toString(),time(r.get("completed_at")));}
    public Effect complete(UUID id,UUID actor,UUID scope,String key,ResourceCommand c,UUID root,long version,Instant at){
        boolean calendar=c.operation()==ResourceCommand.Operation.PUBLISH_CALENDAR;
        jdbc.update("INSERT INTO resource_effects(id,actor_id,scope_id,kind,resource_id,calendar_id,result_version,completed_at) VALUES (?,?,?,?,?,?,?,?)",id,actor,scope,c.operation().kind(),calendar?null:root,calendar?root:null,version,ts(at));
        String domain=keyDomain(actor,scope,c.operation().kind());
        jdbc.update("INSERT INTO resource_command_receipts VALUES (?,?,?,?,?,?,?,1,?)",actor,scope,c.operation().kind(),policy.mac(domain,key),policy.mac(domain+":check",key),policy.mac("b2:resource:request:v1",c.canonical()),policy.mac("b2:resource:body-check:v1",c.canonical()),id);
        return effect(id,scope);
    }
    public List<Segment> segments(String table,UUID version){
        if(!Set.of("resource_calendar_segments","resource_calendar_resolved","resource_occupancy_segments").contains(table))throw new IllegalArgumentException("Invalid closed segment table");
        return jdbc.queryForList("SELECT * FROM "+table+" WHERE version_id=? ORDER BY start_at,end_at,number",version).stream()
            .map(r->new Segment(time(r.get("start_at")),time(r.get("end_at")),((Number)r.get("units")).intValue(),r.get("kind")==null?"OPEN":(String)r.get("kind"),(UUID)r.getOrDefault("evidence_ref",new UUID(0,0)))).toList();
    }
    public Calendar calendar(UUID scope,String kind,UUID resource){
        var roots=jdbc.queryForList("SELECT * FROM resource_calendars WHERE scope_id=? AND kind=? AND resource_id IS NOT DISTINCT FROM ?",scope,kind,resource);
        if(roots.isEmpty())return null;var root=roots.getFirst();UUID version=(UUID)root.get("active_version_id");if(version==null)return null;
        var publication=one("SELECT * FROM resource_calendar_versions WHERE id=? AND scope_id=?",version,scope);
        return new Calendar(root,publication,segments("resource_calendar_resolved",version));
    }
    public Occupancy occupancy(UUID resource,UUID scope,Instant from,Instant until){
        var current=jdbc.queryForList("SELECT v.* FROM resource_occupancy_current c JOIN resource_occupancy_versions v ON v.id=c.version_id WHERE c.resource_id=? AND c.scope_id=?",resource,scope);
        if(current.isEmpty())return null;var p=current.getFirst();
        if(time(p.get("effective_from")).isAfter(from)||time(p.get("effective_until")).isBefore(until))return null;
        return new Occupancy(p,segments("resource_occupancy_segments",(UUID)p.get("id")));
    }
    public List<Map<String,Object>> qualifications(UUID resource,UUID scope){
        var r=resource(resource,scope);if(r.get("qualification_version_id")==null)return null;
        return jdbc.queryForList("SELECT * FROM resource_qualification_entries WHERE version_id=? ORDER BY skill_ref",r.get("qualification_version_id"));
    }
}
