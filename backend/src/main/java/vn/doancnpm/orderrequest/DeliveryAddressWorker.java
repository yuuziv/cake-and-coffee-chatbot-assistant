package vn.doancnpm.orderrequest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.doancnpm.assistant.OllamaAssistant;
import vn.doancnpm.cart.infrastructure.CartStore;

@Component
class DeliveryAddressWorker {
    record Advice(String state,DeliveryAddressAdviceService.Reply result) {}
    private record Job(UUID id,UUID token,int attempt,String address) {}
    private final JdbcTemplate db;
    private final CartStore json;
    private final TransactionTemplate tx;
    private final OllamaAssistant ollama;
    private final boolean enabled;

    DeliveryAddressWorker(JdbcTemplate db,CartStore json,PlatformTransactionManager manager,OllamaAssistant ollama,
                          @Value("${ASSISTANT_ENABLED:false}") boolean enabled){
        this.db=db;this.json=json;this.tx=new TransactionTemplate(manager);this.ollama=ollama;this.enabled=enabled;
    }

    public void work(){
        Job job=tx.execute(status->{
            db.update("""
                UPDATE delivery_address_jobs j SET state='UNAVAILABLE',token=NULL
                FROM customer_delivery_inquiries i WHERE i.id=j.inquiry_id
                  AND j.state IN ('PENDING','RUNNING') AND
                    (i.expires_at<=clock_timestamp() OR i.state NOT IN ('AWAITING_QUOTE','QUOTED','NEEDS_ADDRESS')
                      OR (j.attempts=3 AND j.next_at<=clock_timestamp()))
                """);
            UUID token=UUID.randomUUID();
            return db.query("""
                WITH candidate AS (
                  SELECT inquiry_id FROM delivery_address_jobs
                  WHERE state IN ('PENDING','RUNNING') AND attempts<3 AND next_at<=clock_timestamp()
                  ORDER BY next_at,inquiry_id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE delivery_address_jobs j SET state='RUNNING',attempts=attempts+1,
                    next_at=clock_timestamp()+interval '40 seconds',token=?
                FROM candidate c JOIN customer_delivery_inquiries i ON i.id=c.inquiry_id
                WHERE j.inquiry_id=c.inquiry_id
                RETURNING j.inquiry_id,j.attempts,i.address_snapshot
                """,(rs,n)->new Job(rs.getObject(1,UUID.class),token,rs.getInt(2),rs.getString(3)),token)
                .stream().findFirst().orElse(null);
        });
        if(job==null)return;
        String result=null;
        if(enabled){
            try{
                var address=json.decode(job.address(),Map.class);
                var geography=new LinkedHashMap<String,String>();
                for(String key:List.of("province_or_city","ward_or_commune","district_or_area","detail_address")){
                    String value=Objects.toString(address.get(key),"");
                    geography.put(key,value.substring(0,value.offsetByCodePoints(0,Math.min(220,value.codePointCount(0,value.length())))));
                }
                result=json.json(DeliveryAddressAdviceService.parse(ollama.addressAdvice(json.json(geography))));
            }catch(RuntimeException unavailable){
                // Retry within the lease budget. Address and model output are intentionally not logged.
            }
        }
        String state=result!=null?"COMPLETE":!enabled||job.attempt()==3?"UNAVAILABLE":"PENDING";
        db.update("""
            UPDATE delivery_address_jobs j SET state=?,result=?::jsonb,token=NULL,
                next_at=clock_timestamp()+make_interval(secs=>?::integer)
            FROM customer_delivery_inquiries i WHERE i.id=j.inquiry_id AND j.inquiry_id=? AND j.token=?
              AND i.expires_at>clock_timestamp() AND i.state IN ('AWAITING_QUOTE','QUOTED','NEEDS_ADDRESS')
            """,state,result,job.attempt()*10,job.id(),job.token());
    }

    Advice read(UUID id){
        return db.query("SELECT state,result FROM delivery_address_jobs WHERE inquiry_id=?",(rs,n)->{
            String result=rs.getString("result");
            return new Advice(rs.getString("state"),result==null?null:json.decode(result,DeliveryAddressAdviceService.Reply.class));
        },id).stream().findFirst().orElse(new Advice("UNAVAILABLE",null));
    }
}
