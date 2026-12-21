package vn.doancnpm.orderrequest;

import java.util.UUID;
import java.math.BigDecimal;
import vn.doancnpm.delivery.domain.DistanceFeePolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class StoreDeliveryPolicy {
    static final String MANUAL="MANUAL_DISTANCE_V1";
    record Fee(int freeMetres,int maxMetres,int stepMetres,int feePerStepVnd) {
        static Fee defaults(){return new Fee(2000,5000,1000,5000);}
        Fee {
            if(freeMetres<0||maxMetres<freeMetres||maxMetres>100000||stepMetres<1||stepMetres>100000
                    ||feePerStepVnd<0||feePerStepVnd>1000000||(maxMetres-freeMetres+stepMetres-1)/stepMetres>100)
                throw OrderRequestProblem.invalid();
        }
        long quote(int metres) {
            return new DistanceFeePolicy(BigDecimal.valueOf(freeMetres),BigDecimal.valueOf(maxMetres),
                    BigDecimal.valueOf(stepMetres),feePerStepVnd).feeVnd(BigDecimal.valueOf(metres))
                    .orElseThrow(()->new OrderRequestProblem(422,"DELIVERY_OUT_OF_RANGE"));
        }
    }
    record Settings(Long version, String mode, boolean enabled, boolean cod, boolean vnpay, Fee fee) {
        boolean manual() { return MANUAL.equals(mode); }
        void requireManual() { if(!manual())throw new OrderRequestProblem(503,"STORE_DELIVERY_NOT_CONFIGURED"); }
        void requirePayment(boolean online) {
            if (!enabled) throw new OrderRequestProblem(503,"DELIVERY_DISABLED");
            if (online ? !vnpay : !cod) throw new OrderRequestProblem(503,"DELIVERY_PAYMENT_UNAVAILABLE");
        }

    }
    private final JdbcTemplate db;
    StoreDeliveryPolicy(JdbcTemplate db) { this.db=db; }

    void lock(UUID store, boolean write) {
        // Serialize first insert too. All callers already have the User and store fences.
        db.queryForList("SELECT pg_advisory_xact_lock"+(write?"":"_shared")+"(hashtextextended(?,0))",
                "customer-store-delivery:"+store);
    }

    Settings read(UUID store) {
        return db.query("""
                SELECT version,fee_mode,delivery_enabled,cod_enabled,vnpay_delivery_enabled,free_m,max_m,step_m,step_vnd
                FROM customer_store_delivery_settings WHERE store_id=?
                """,(rs,n)->new Settings(rs.getLong("version"),rs.getString("fee_mode"),
                rs.getBoolean("delivery_enabled"),rs.getBoolean("cod_enabled"),rs.getBoolean("vnpay_delivery_enabled"),
                new Fee(rs.getInt("free_m"),rs.getInt("max_m"),rs.getInt("step_m"),rs.getInt("step_vnd"))),store)
                .stream().findFirst().orElse(new Settings(null,"ZONE_FIXED_V1",true,true,true,Fee.defaults()));
    }
}
