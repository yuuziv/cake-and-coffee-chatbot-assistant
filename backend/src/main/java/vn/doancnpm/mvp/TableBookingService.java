package vn.doancnpm.mvp;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.doancnpm.orderrequest.OrderRequestStoreAuthority;

@Service
class TableBookingService {
    static final ZoneId ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    private final MvpAuthority a;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;

    TableBookingService(MvpAuthority a,ObjectProvider<OrderRequestStoreAuthority> stores){this.a=a;this.stores=stores;}

    record Settings(boolean enabled,LocalTime opensAt,LocalTime closesAt,int durationMinutes,int horizonDays,int holdMinutes,String version) {}
    record Table(UUID id,String label,int seats,boolean active,String version,String displayName,String zone,int sortOrder) {}
    record Reservation(UUID id,UUID tableId,String tableLabel,int partySize,Instant startsAt,Instant endsAt,
                       Instant holdUntil,String state,String version,String note) {}
    record Board(Settings settings,List<Table> tables,List<Reservation> reservations,boolean canOperate) {}
    record TableChange(UUID id,String label,int seats,boolean active,String version,String displayName,String zone,int sortOrder) {}
    private static final String STATE="""
        CASE WHEN state='PENDING' AND hold_until<=clock_timestamp() THEN 'EXPIRED' ELSE state END
        """;

    UUID store(){
        var provider=stores.getIfUnique();
        if(provider==null)throw new MvpProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");
        return provider.requireCurrentStore().storeId();
    }
    private MvpAuthority.Access staff(Authentication auth){
        return a.access(auth,Set.of(),"can_accept|can_manage_queue","ORDER_STORE_READ");
    }
    void lock(UUID store){
        a.db.queryForList("SELECT pg_advisory_xact_lock(hashtextextended(?,0))","table-bookings:"+store);
    }
    private Instant now(){return a.db.queryForObject("SELECT clock_timestamp()",Timestamp.class).toInstant();}
    private void expire(UUID store,Instant now){
        a.db.update("UPDATE table_bookings SET state='EXPIRED',version=version+1 WHERE store_id=? AND state='PENDING' AND hold_until<=?",store,Timestamp.from(now));
    }

    @Transactional
    public void expirePending(){
        for(UUID store:a.db.queryForList("SELECT store_id FROM table_booking_settings ORDER BY store_id",UUID.class)){
            lock(store);
            expire(store,now());
        }
    }

    @Transactional
    Board board(Authentication auth,LocalDate day){
        a.identity.lock(auth,Set.of());
        UUID store=store(),actor=a.identity.actor(auth);
        boolean owner=a.business.owner(actor,store),manager=a.business.manager(actor,store);
        boolean operator=a.identity.normalPermission(actor,"ORDER_STORE_READ")&&Boolean.TRUE.equals(a.db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM order_request_staff_memberships
                WHERE user_id=? AND store_id=? AND active AND (can_accept OR can_manage_queue))
            """,Boolean.class,actor,store));
        if(!owner&&!manager&&!operator)throw new AccessDeniedException("Current booking authority required");
        if(day.getYear()<2000||day.getYear()>9998)throw MvpProblem.invalid();
        var start=day.atStartOfDay(ZONE).toInstant();
        var end=day.plusDays(1).atStartOfDay(ZONE).toInstant();
        var entries=query("WHERE store_id=? AND starts_at>=? AND starts_at<? ORDER BY starts_at,id LIMIT 501",
                store,Timestamp.from(start),Timestamp.from(end));
        if(entries.size()>500)throw new MvpProblem(422,"TABLE_BOOKING_SCHEDULE_LIMIT");
        return new Board(settings(store),tables(store),entries,!owner&&operator);
    }

    @Transactional
    Reservation transition(Authentication auth,UUID id,String action,String version,String key){
        var scope=staff(auth);
        if(a.business.owner(scope.actor(),scope.store()))throw new AccessDeniedException("Owner supervision only");
        if(version==null)throw MvpProblem.invalid();
        String operation="TABLE_"+action;
        var request=Map.of("id",id,"version",version);
        var replay=a.replay(scope,key,operation,request);
        if(replay!=null)return find(scope,replay);
        lock(scope.store());
        var clock=now();
        expire(scope.store(),clock);
        var current=find(scope,id);
        if(!current.version().equals(version))throw new MvpProblem(409,"MVP_STALE");
        boolean preArrival=Set.of("PENDING","CONFIRMED").contains(current.state())&&clock.isBefore(current.startsAt());
        String next=switch(action){
            case "CONFIRM" -> preArrival&&"PENDING".equals(current.state())?"CONFIRMED":null;
            case "DECLINE" -> preArrival?"DECLINED":null;
            case "COMPLETE" -> "CHECKED_IN".equals(current.state()) && !Boolean.TRUE.equals(a.db.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM table_service_sessions WHERE store_id=? AND legacy_booking_id=?)
                    """,Boolean.class,scope.store(),id))?"COMPLETED":null;
            case "NO_SHOW" -> "CONFIRMED".equals(current.state())
                    &&!clock.isBefore(current.startsAt().plusSeconds(900))?"NO_SHOW":null;
            default -> null;
        };
        if(next==null)throw new MvpProblem(409,"TABLE_BOOKING_STATE");
        a.db.update("UPDATE table_bookings SET state=?,version=version+1 WHERE id=?",next,id);
        a.receipt(scope,key,operation,request,id);
        a.audit.record(scope.actor(),operation,"TABLE_BOOKING",id,"Cập nhật trạng thái đặt bàn");
        return find(scope,id);
    }

    @Transactional
    Settings configure(Authentication auth,Settings change,String key){
        var scope=a.owner(auth);
        if(change.opensAt()==null||change.closesAt()==null||!change.opensAt().isBefore(change.closesAt())
                ||change.closesAt().toSecondOfDay()-change.opensAt().toSecondOfDay()<change.durationMinutes()*60L
                ||change.durationMinutes()<30||change.durationMinutes()>240||change.durationMinutes()%30!=0
                ||change.horizonDays()<1||change.horizonDays()>30||change.holdMinutes()<2||change.holdMinutes()>30)
            throw MvpProblem.invalid();
        var replay=a.replay(scope,key,"TABLE_SETTINGS",change);
        if(replay!=null)return settings(scope.store());
        lock(scope.store());
        var current=settings(scope.store());
        if(!current.version().equals(change.version()))throw new MvpProblem(409,"MVP_STALE");
        a.db.update("""
          INSERT INTO table_booking_settings(store_id,enabled,opens_at,closes_at,duration_minutes,horizon_days,hold_minutes,version)
          VALUES (?,?,?,?,?,?,?,1)
          ON CONFLICT(store_id) DO UPDATE SET enabled=excluded.enabled,opens_at=excluded.opens_at,closes_at=excluded.closes_at,
          duration_minutes=excluded.duration_minutes,horizon_days=excluded.horizon_days,hold_minutes=excluded.hold_minutes,
          version=table_booking_settings.version+1
          """,scope.store(),change.enabled(),change.opensAt(),change.closesAt(),change.durationMinutes(),change.horizonDays(),change.holdMinutes());
        a.receipt(scope,key,"TABLE_SETTINGS",change,scope.store());
        a.audit.record(scope.actor(),"TABLE_SETTINGS","STORE",scope.store(),"Cập nhật cấu hình đặt bàn");
        return settings(scope.store());
    }

    @Transactional
    Table saveTable(Authentication auth,TableChange change,String key){
        var scope=a.owner(auth);
        String label=note(change.label(),12).toUpperCase(Locale.ROOT);
        String name=note(change.displayName(),80),zone=note(change.zone(),80);
        if(label.length()>12||change.sortOrder()<0)throw MvpProblem.invalid();
        if(label.isEmpty()||change.seats()<1||change.seats()>24)throw MvpProblem.invalid();
        var replay=a.replay(scope,key,"TABLE_SAVE",change);
        if(replay!=null)return table(scope.store(),replay);
        lock(scope.store());
        UUID id=change.id();
        boolean duplicate=Boolean.TRUE.equals(a.db.queryForObject("""
          SELECT EXISTS(SELECT 1 FROM cafe_tables WHERE store_id=? AND upper(btrim(label))=? AND id IS DISTINCT FROM ?)
          """,Boolean.class,scope.store(),label,id));
        if(duplicate)throw new MvpProblem(409,"TABLE_LABEL_EXISTS");
        if(id==null){
            if(!"0".equals(change.version()))throw MvpProblem.invalid();
            id=UUID.randomUUID();
            a.db.update("INSERT INTO cafe_tables(id,store_id,label,seats,active,display_name,zone,sort_order) VALUES(?,?,?,?,?,?,?,?)",id,scope.store(),label,change.seats(),change.active(),name,zone,change.sortOrder());
        }else{
            var old=table(scope.store(),id);
            if(!old.version().equals(change.version()))throw new MvpProblem(409,"MVP_STALE");
            if((!change.active()||change.seats()<old.seats())&&Boolean.TRUE.equals(a.db.queryForObject("""
               SELECT EXISTS(SELECT 1 FROM table_bookings WHERE store_id=? AND table_id=? AND ends_at>clock_timestamp()
                  AND (state IN('CHECKED_IN','CONFIRMED') OR (state='PENDING' AND hold_until>clock_timestamp()))
                  AND (NOT ? OR party_size>?))
                 OR EXISTS(SELECT 1 FROM table_service_reservations WHERE store_id=? AND table_id=? AND ends_at>now()
                    AND state IN ('CONFIRMED','CHECKED_IN') AND (NOT ? OR party_size>?))
                 OR EXISTS(SELECT 1 FROM table_service_sessions WHERE store_id=? AND table_id=? AND closed_at IS NULL
                    AND (NOT ? OR guest_count>?))
               """,Boolean.class,scope.store(),id,change.active(),change.seats(),
                   scope.store(),id,change.active(),change.seats(),scope.store(),id,change.active(),change.seats())))throw new MvpProblem(409,"TABLE_HAS_BOOKINGS");
            a.db.update("UPDATE cafe_tables SET label=?,seats=?,active=?,display_name=?,zone=?,sort_order=?,version=version+1 WHERE id=?",label,change.seats(),change.active(),name,zone,change.sortOrder(),id);
        }
        a.receipt(scope,key,"TABLE_SAVE",change,id);
        a.audit.record(scope.actor(),"TABLE_SAVE","CAFE_TABLE",id,"Cập nhật bàn phục vụ");
        return table(scope.store(),id);
    }

    private Settings settings(UUID store){
        return a.db.query("SELECT * FROM table_booking_settings WHERE store_id=?",(rs,n)->new Settings(rs.getBoolean("enabled"),
            rs.getObject("opens_at",LocalTime.class),rs.getObject("closes_at",LocalTime.class),rs.getInt("duration_minutes"),
            rs.getInt("horizon_days"),rs.getInt("hold_minutes"),rs.getString("version")),store)
            .stream().findFirst().orElse(new Settings(false,LocalTime.of(8,0),LocalTime.of(21,0),90,7,10,"0"));
    }
    private List<Table> tables(UUID store){return tableQuery("WHERE store_id=? ORDER BY label,id LIMIT 100",store);}
    private Table table(UUID store,UUID id){return tableQuery("WHERE store_id=? AND id=?",store,id).stream().findFirst()
            .orElseThrow(()->new MvpProblem(404,"MVP_NOT_FOUND"));}
    private List<Table> tableQuery(String filter,Object...params){
        return a.db.query("SELECT id,label,seats,active,version,display_name,zone,sort_order FROM cafe_tables "+filter,(rs,n)->new Table(rs.getObject("id",UUID.class),
            rs.getString("label"),rs.getInt("seats"),rs.getBoolean("active"),rs.getString("version"),rs.getString("display_name"),rs.getString("zone"),rs.getInt("sort_order")),params);
    }
    private Reservation find(MvpAuthority.Access scope,UUID id){
        var rows=query("WHERE store_id=? AND id=?",scope.store(),id);
        return rows.stream().findFirst().orElseThrow(()->new MvpProblem(404,"MVP_NOT_FOUND"));
    }
    private List<Reservation> query(String filter,Object...args){
        return a.db.query("SELECT *, "+STATE+" effective_state FROM table_bookings "+filter,
            (rs,n)->new Reservation(rs.getObject("id",UUID.class),rs.getObject("table_id",UUID.class),rs.getString("table_label"),
            rs.getInt("party_size"),rs.getTimestamp("starts_at").toInstant(),rs.getTimestamp("ends_at").toInstant(),
            rs.getTimestamp("hold_until").toInstant(),rs.getString("effective_state"),rs.getString("version"),rs.getString("note")),args);
    }
    static String note(String value,int max){
        String clean=value==null?"":value.strip();
        if(clean.codePointCount(0,clean.length())>max||clean.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))
            throw MvpProblem.invalid();
        return clean;
    }
}
