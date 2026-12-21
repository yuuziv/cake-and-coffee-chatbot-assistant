package vn.doancnpm.capacity.application;

import java.util.*;
import vn.doancnpm.capacity.domain.PlannerModel.Bundle;

/** Trusted read-only port, called inside the planner RR. No runtime publisher or synthetic enable flag.
 * A provider must read its version selection in this same transaction, return immutable bounded evidence,
 * and perform no network work. Only disposable tests provide a complete implementation in this slice. */
public interface PlannerEvidenceSource {
    record Scopes(UUID inventory,UUID resources) {
        public Scopes {if(inventory==null||resources==null)throw new IllegalArgumentException("Missing fixed scopes");}
    }
    Optional<Scopes> scopes();
    Optional<Bundle> load(Scopes scopes);
}
