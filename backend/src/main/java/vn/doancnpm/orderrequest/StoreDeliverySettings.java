package vn.doancnpm.orderrequest;

import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.doancnpm.cart.domain.CartSelection;
import vn.doancnpm.cart.infrastructure.CartStore;
import vn.doancnpm.common.audit.BusinessAudit;
import vn.doancnpm.identity.application.IdentityWriteFence;
import vn.doancnpm.identity.application.StoreBusinessAuthority;
import vn.doancnpm.mvp.VnpaySandboxService;

@Service
class StoreDeliverySettings {
    record Address(String provinceOrCity,String wardOrCommune,String districtOrArea,String detailAddress,String handoffNote) {}
    record Change(String expectedVersion,Address address,boolean deliveryEnabled,String feeMode,
                  boolean codEnabled,boolean vnpayDeliveryEnabled,String reason,StoreDeliveryPolicy.Fee fee) {}
    record View(UUID storeId,boolean canEdit,String version,Address address,boolean deliveryEnabled,
                String feeMode,boolean codEnabled,boolean vnpayDeliveryEnabled,boolean sandboxAvailable,
                boolean ready,String reason,StoreDeliveryPolicy.Fee fee) {}
    private record Access(UUID actor,UUID store,boolean owner,long version) {}
    private final JdbcTemplate db;
    private final IdentityWriteFence identity;
    private final StoreBusinessAuthority authority;
    private final ObjectProvider<OrderRequestStoreAuthority> stores;
    private final StoreDeliveryPolicy policy;
    private final VnpaySandboxService sandbox;
    private final BusinessAudit audit;
    private final CartStore json;
    private final TransactionTemplate tx;

    StoreDeliverySettings(JdbcTemplate db,IdentityWriteFence identity,StoreBusinessAuthority authority,
                          ObjectProvider<OrderRequestStoreAuthority> stores,StoreDeliveryPolicy policy,
                          VnpaySandboxService sandbox,BusinessAudit audit,
                          CartStore json,PlatformTransactionManager manager){
        this.db=db;this.identity=identity;this.authority=authority;this.stores=stores;this.policy=policy;
        this.sandbox=sandbox;this.audit=audit;this.json=json;this.tx=new TransactionTemplate(manager);
    }

    private Access access(Authentication auth,boolean ownerOnly,boolean write){
        identity.lock(auth,Set.of());
        UUID store;
        try { store=stores.getIfUnique().requireCurrentStore().storeId(); }
        catch(RuntimeException unavailable){throw new OrderRequestProblem(503,"STORE_CONFIGURATION_UNAVAILABLE");}
        UUID actor=identity.actor(auth);
        if(ownerOnly)authority.requireOwner(actor,store);
        else authority.manage(actor,store);
        boolean owner=ownerOnly||authority.owner(actor,store);
        policy.lock(store,write);
        Long version=policy.read(store).version();
        return new Access(actor,store,owner,version==null?0:version);
    }

    View get(Authentication auth){return tx.execute(status->view(access(auth,false,false)));}

    View save(Authentication auth,String key,Change change){
        if(key==null||!key.matches("[!-~]{1,128}"))throw OrderRequestProblem.invalid();
        return tx.execute(status->{
            var a=access(auth,true,true);
            String keyHash=CartSelection.hash(key);
            var normalized=new Change(change.expectedVersion(),change.address(),change.deliveryEnabled(),change.feeMode(),
                    change.codEnabled(),change.vnpayDeliveryEnabled(),text(change.reason(),0,240),change.fee());
            String hash=CartSelection.hash(json.json(normalized));
            var legacy= new LinkedHashMap<>(json.decode(json.json(change),Map.class));
            legacy.remove("fee");
            var receipt=db.queryForList("SELECT operation,request_hash FROM mvp_commands WHERE actor_id=? AND store_id=? AND key_hash=?",
                    a.actor(),a.store(),keyHash);
            if(!receipt.isEmpty()){
                var previous=receipt.getFirst();
                if(!"STORE_DELIVERY_SETTINGS".equals(previous.get("operation"))||(!hash.equals(previous.get("request_hash"))
                           && !(change.fee()==null&&CartSelection.hash(json.json(legacy)).equals(previous.get("request_hash")))))
                    throw new OrderRequestProblem(409,"MVP_KEY_REUSED");
                return view(a);
            }
            if(a.version()!=CartSelection.version(change.expectedVersion()))throw stale();
            String reason=normalized.reason().isEmpty()?"STORE_DELIVERY_SETTINGS_UPDATED":normalized.reason();
            var fee=change.fee()==null?policy.read(a.store()).fee():change.fee();
            if(!StoreDeliveryPolicy.MANUAL.equals(change.feeMode()))throw OrderRequestProblem.invalid();
            var address=change.address();
            String city=text(address.provinceOrCity(),1,120),ward=text(address.wardOrCommune(),1,120);
            String district=text(address.districtOrArea(),0,120),detail=text(address.detailAddress(),1,500);
            String note=text(address.handoffNote(),0,500);
            if(change.vnpayDeliveryEnabled()&&!sandbox.available())throw new OrderRequestProblem(503,"VNPAY_SANDBOX_UNAVAILABLE");
            if(change.deliveryEnabled()&&!change.codEnabled()&&!change.vnpayDeliveryEnabled())
                throw new OrderRequestProblem(422,"DELIVERY_PAYMENT_UNAVAILABLE");
            db.update("""
                    INSERT INTO customer_store_delivery_settings(store_id,province_or_city,ward_or_commune,district_or_area,
                       detail_address,handoff_note,delivery_enabled,fee_mode,cod_enabled,vnpay_delivery_enabled,version,updated_by,free_m,max_m,step_m,step_vnd)
                    VALUES (?,?,?,?,?,?,?,'MANUAL_DISTANCE_V1',?,?,?,?,?,?,?,?)
                    ON CONFLICT(store_id) DO UPDATE SET province_or_city=excluded.province_or_city,ward_or_commune=excluded.ward_or_commune,
                       district_or_area=excluded.district_or_area,detail_address=excluded.detail_address,handoff_note=excluded.handoff_note,
                       delivery_enabled=excluded.delivery_enabled,fee_mode=excluded.fee_mode,cod_enabled=excluded.cod_enabled,
                       vnpay_delivery_enabled=excluded.vnpay_delivery_enabled,version=excluded.version,
                       updated_by=excluded.updated_by,updated_at=clock_timestamp(),
                       free_m=excluded.free_m,max_m=excluded.max_m,step_m=excluded.step_m,step_vnd=excluded.step_vnd
                    """,a.store(),city,ward,district,detail,note,change.deliveryEnabled(),change.codEnabled(),
                    change.vnpayDeliveryEnabled(),a.version()+1,a.actor(),fee.freeMetres(),fee.maxMetres(),fee.stepMetres(),fee.feePerStepVnd());
            db.update("""
                    INSERT INTO mvp_commands(actor_id,store_id,key_hash,request_hash,operation,resource_id)
                    VALUES (?,?,?,?,'STORE_DELIVERY_SETTINGS',?)
                    """,a.actor(),a.store(),keyHash,hash,a.store());
            audit.record(a.actor(),"STORE_DELIVERY_SETTINGS_UPDATED","STORE",a.store(),reason);
            return view(a);
        });
    }

    private View view(Access a){
        var settings=policy.read(a.store());
        var row=row(a.store());
        boolean online=sandbox.available();
        boolean enabled=settings.manual()&&settings.enabled();
        boolean ready=enabled&&(settings.cod()||settings.vnpay()&&online);
        String reason=!settings.manual()?"STORE_DELIVERY_NOT_CONFIGURED":!enabled?"DELIVERY_DISABLED":
                !ready?"DELIVERY_PAYMENT_UNAVAILABLE":null;
        return new View(a.store(),a.owner(),settings.version()==null?"0":settings.version().toString(),
                row.isEmpty()?null:address(row),enabled,settings.mode(),settings.cod(),settings.vnpay(),online,ready,reason,settings.fee());
    }

    static String text(String value,int min,int max){
        String checked=value==null?"":value.strip();
        int length=checked.codePointCount(0,checked.length());
        if(length<min||length>max||checked.codePoints().anyMatch(cp->Character.isISOControl(cp)||Character.getType(cp)==Character.FORMAT))
            throw OrderRequestProblem.invalid();
        return checked;
    }

    private Map<String,Object> row(UUID store){
        return db.queryForList("SELECT * FROM customer_store_delivery_settings WHERE store_id=?",store)
                .stream().findFirst().orElseGet(Map::of);
    }
    private static Address address(Map<String,Object> r){
        return new Address((String)r.get("province_or_city"),(String)r.get("ward_or_commune"),(String)r.get("district_or_area"),
                (String)r.get("detail_address"),(String)r.get("handoff_note"));
    }
    private static OrderRequestProblem stale(){return new OrderRequestProblem(409,"MVP_STALE");}
}
