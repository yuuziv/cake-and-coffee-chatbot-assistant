package vn.doancnpm.delivery.authority.domain;

import java.math.BigDecimal;
import java.util.List;

/** Caller-supplied, separately justified components. No Haversine/default error budget. */
public record DistanceUncertainty(BigDecimal solver, BigDecimal model, BigDecimal datum,
                                  BigDecimal shopRepresentation, BigDecimal destinationRepresentation,
                                  BigDecimal shopPin, BigDecimal destinationPin) {
    public DistanceUncertainty {
        for (var value : new BigDecimal[]{solver,model,datum,shopRepresentation,destinationRepresentation,shopPin,destinationPin})
            if (value == null || value.signum() < 0) throw AuthorityProblem.unready();
    }
    public record Interval(BigDecimal lower, BigDecimal upper) {}
    public Interval around(BigDecimal metres) {
        if (metres == null || metres.signum() < 0) throw AuthorityProblem.invalid();
        var sum = List.of(solver,model,datum,shopRepresentation,destinationRepresentation,shopPin,destinationPin)
            .stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Interval(metres.subtract(sum).max(BigDecimal.ZERO), metres.add(sum));
    }
}
