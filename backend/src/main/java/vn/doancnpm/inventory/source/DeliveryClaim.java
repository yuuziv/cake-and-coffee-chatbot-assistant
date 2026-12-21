package vn.doancnpm.inventory.source;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.doancnpm.inventory.domain.InventoryProblem;

/** Exact one-ingredient evidence witness. References are identifiers, never proof. */
public record DeliveryClaim(UUID scope, UUID party, UUID occurrence, UUID document, UUID evidence,
        UUID physicalLine, UUID line, UUID location, UUID ingredient, UUID unit, UUID batch,
        BigDecimal quantity, Instant receivedAt, Instant expiresAt, Instant validUntil) {
    public DeliveryClaim {
        for (Object value : new Object[]{scope,party,occurrence,document,evidence,physicalLine,line,
                location,ingredient,unit,batch,quantity,receivedAt,expiresAt,validUntil})
            if (Objects.isNull(value)) throw InventoryProblem.invalid();
        quantity=quantity.stripTrailingZeros();
        if (quantity.signum()<=0 || quantity.scale()>6
                || quantity.compareTo(new BigDecimal("999999999999999999.999999"))>0
                || !expiresAt.isAfter(receivedAt) || !validUntil.isAfter(receivedAt)
                || validUntil.isAfter(expiresAt)) throw InventoryProblem.invalid();
        for (Instant value : new Instant[]{receivedAt,expiresAt,validUntil})
            if (value.getNano()%1000!=0 || value.isBefore(Instant.parse("0001-01-01T00:00:00Z"))
                    || value.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) throw InventoryProblem.invalid();
    }
    @Override public String toString(){return "DeliveryClaim[restricted]";}
}
