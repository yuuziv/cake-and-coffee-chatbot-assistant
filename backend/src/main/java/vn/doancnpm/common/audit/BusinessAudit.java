package vn.doancnpm.common.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.UUID;

/** Public cross-module application boundary for transactional business audit, backed by V1/V2. */
@Service
public class BusinessAudit {
    public record Actor(String reference) {
        public Actor {if(reference==null||!(reference.equals("ANONYMOUS")||reference.equals("SYSTEM")||reference.matches("[a-f0-9-]{36}"))) throw new IllegalArgumentException("Invalid audit actor");}
        public static Actor user(UUID id) {return new Actor(id.toString());}
        public static Actor anonymous() {return new Actor("ANONYMOUS");}
    }
    private final JdbcTemplate jdbc;
    public BusinessAudit(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void record(UUID actor,String action,String resource,UUID id,String reason) {
        record(Actor.user(actor),action,resource,id,reason);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void record(Actor actor,String action,String resource,UUID id,String reason) {
        jdbc.update("INSERT INTO audit_events(actor_ref,action,resource_type,resource_ref,outcome,reason,trace_ref) VALUES (?,?,?,?,?,?,?)",
            actor.reference(),action,resource,id.toString(),"SUCCESS",reason,UUID.randomUUID().toString());
    }
}
