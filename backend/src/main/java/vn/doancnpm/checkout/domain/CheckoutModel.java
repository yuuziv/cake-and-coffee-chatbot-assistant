package vn.doancnpm.checkout.domain;

import static vn.doancnpm.checkout.domain.CheckoutProblem.*;

import vn.doancnpm.capacity.domain.PlannerModel;

import java.time.Instant;
import java.util.*;

/**
 * Internal closed typed v1. These records grant neither a browser route nor operational authority.
 */
public final class CheckoutModel {
    private CheckoutModel() {}

    public record Request(
            UUID cartId,
            long cartVersion,
            Instant from,
            Instant until,
            PlannerModel.Window window) {
        public Request {
            if (cartId == null || cartVersion < 0 || window == null) throw invalid();
            try {
                PlannerModel.interval(from, until);
                if (window.start().isBefore(from) || window.end().isAfter(until)) throw invalid();
            } catch (IllegalArgumentException | vn.doancnpm.capacity.domain.PlannerProblem e) {
                throw invalid();
            }
        }
    }

    public record Admission(
            Request request, UUID planVersion, String expectedTotalVnd, String consentDigest) {
        public Admission {
            if (request == null
                    || planVersion == null
                    || expectedTotalVnd == null
                    || !expectedTotalVnd.matches("0|[1-9][0-9]{0,18}")
                    || consentDigest == null
                    || !consentDigest.matches("[a-f0-9]{128}")) throw invalid();
            try {
                Long.parseLong(expectedTotalVnd);
            } catch (NumberFormatException e) {
                throw invalid();
            }
        }

        @Override
        public String toString() {
            return "Admission[restricted]";
        }
    }

    public record Preview(
            UUID planVersion,
            String totalVnd,
            String consentDigest,
            boolean catalogChanged,
            Instant asOf,
            boolean resourcesReserved) {
        public Preview {
            if (resourcesReserved) throw new IllegalArgumentException("Preview never reserves");
        }
    }

    /**
     * Immutable historical issuance, including replay. Current status comes from readOrder, never
     * this record.
     */
    public record Issued(
            UUID orderId,
            String stateAtIssue,
            String amountVnd,
            Instant createdAt,
            Instant expiresAt,
            PlannerModel.Window window,
            UUID effectId) {}

    /** Immutable original own-cancellation receipt, not a mutable current-order observation. */
    public record Cancelled(UUID orderId,String stateAtCancel,String version,Instant cancelledAt,UUID effectId) {}

    public record Publication(UUID versionId, long revision, UUID effectId) {}

    public record OrderView(
            UUID id,
            String state,
            String amountVnd,
            Instant createdAt,
            Instant expiresAt,
            PlannerModel.Window window,
            List<Map<String, Object>> items,
            boolean overdueHeld) {
        public OrderView {
            items = List.copyOf(items);
        }

        @Override
        public String toString() {
            return "OwnOrderView[restricted]";
        }
    }

    public static String key(String value) {
        if (value == null || !value.matches("[!-~]{1,128}")) throw invalid();
        return value;
    }
}
