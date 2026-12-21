package vn.doancnpm.payment.domain;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

public final class PaymentModel {
    private PaymentModel() {}

    public static final JsonMapper JSON =
            JsonMapper.builder()
                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build();

    public record Intent(
            UUID intentId,
            UUID orderId,
            String amountVnd,
            String transferReference,
            Instant expiresAt,
            String instructions,
            UUID effectId) {
        @Override
        public String toString() {
            return "PaymentIntent[SIMULATED,restricted]";
        }
    }

    public record Delivery(UUID deliveryId, UUID inboxId, String outcome, UUID effectId) {}

    public record Result(UUID inboxId, UUID caseId, long version, String reason, UUID effectId) {}

    public record Status(
            UUID orderId, String orderState, String paymentState, boolean reviewRequired) {}

    public record CaseView(
            UUID caseId,
            long version,
            String status,
            List<String> reasons,
            boolean hasEarlierEvents) {}

    /** Defensive copies: transport bytes cannot change after verification. */
    public record Envelope(UUID keyId, Instant sentAt, String nonce, byte[] raw, String signature) {
        public Envelope {
            raw = raw == null ? null : raw.clone();
        }

        @Override
        public byte[] raw() {
            return raw == null ? null : raw.clone();
        }

        @Override
        public String toString() {
            return "PaymentEnvelope[restricted]";
        }
    }

    public record Event(
            String eventId,
            int revision,
            String transactionId,
            String amount,
            String currency,
            String recipient,
            String reference,
            Instant postedAt,
            String status) {
        @Override
        public String toString() {
            return "PaymentEvent[SIMULATED,restricted]";
        }
    }

    public static byte[] signed(Envelope e) {
        byte[] prefix =
                ("PE:SIMULATED:1\n" + e.keyId() + "\n" + e.sentAt() + "\n" + e.nonce() + "\n")
                        .getBytes(StandardCharsets.US_ASCII);
        byte[] body = e.raw();
        byte[] result = Arrays.copyOf(prefix, prefix.length + body.length);
        System.arraycopy(body, 0, result, prefix.length, body.length);
        return result;
    }

    public static void key(String s) {
        if (s == null || !s.matches("[!-~]{1,128}")) invalid();
    }

    public static void time(Instant t) {
        if (t == null
                || t.getNano() % 1000 != 0
                || t.isBefore(Instant.parse("2000-01-01T00:00:00Z"))
                || t.isAfter(Instant.parse("2100-01-01T00:00:00Z"))) invalid();
    }

    public static Event parse(byte[] raw) {
        try {
            // The signed source contract and JSONB storage both use strict UTF-8.
            // Byte-parser auto-detection/replacement must not change a verified event identity.
            String json =
                    StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(raw))
                            .toString();
            // Preserve the existing BOM-free ingress profile; reject before durable writes.
            if (json.startsWith("\uFEFF")) invalid();
            var n = JSON.readTree(json);
            var fields =
                    Set.of(
                            "contract",
                            "eventId",
                            "revision",
                            "transactionId",
                            "amount",
                            "currency",
                            "recipient",
                            "reference",
                            "postedAt",
                            "status");
            if (!n.isObject() || n.size() != fields.size()) invalid();
            for (String f : fields) if (!n.has(f)) invalid();
            for (String f : fields)
                if (!f.equals("revision") && !f.equals("postedAt") && !n.get(f).isString())
                    invalid();
            if (!n.get("contract").asString().equals("SIMULATED:1")
                    || !n.get("revision").isInt()
                    || n.get("revision").asInt() < 0
                    || n.get("revision").asInt() > 10000) invalid();
            String event = n.get("eventId").asString(),
                    transaction = n.get("transactionId").asString(),
                    amount = n.get("amount").asString(),
                    currency = n.get("currency").asString(),
                    recipient = n.get("recipient").asString(),
                    reference = n.get("reference").asString(),
                    status = n.get("status").asString();
            if (!event.matches("[A-Za-z0-9_-]{1,96}")
                    || !transaction.matches("[A-Za-z0-9_-]{1,96}")
                    || !amount.matches("[0-9]{1,30}(\\.[0-9]{1,6})?")
                    || !currency.matches("[A-Z]{3}")
                    || !recipient.matches("SIMULATED-[a-f0-9-]{36}")
                    || !reference.matches("[A-Za-z0-9_-]{1,160}")
                    || !Set.of("POSTED", "PENDING", "REVERSED", "UNKNOWN").contains(status))
                invalid();
            Instant posted = null;
            if (!n.get("postedAt").isNull()) {
                if (!n.get("postedAt").isString()) invalid();
                posted = Instant.parse(n.get("postedAt").asString());
                time(posted);
            }
            return new Event(
                    event,
                    n.get("revision").asInt(),
                    transaction,
                    amount,
                    currency,
                    recipient,
                    reference,
                    posted,
                    status);
        } catch (RuntimeException | CharacterCodingException e) {
            throw new PaymentProblem(PaymentProblem.Code.INVALID_REQUEST);
        }
    }

    public static Long exactVnd(Event e) {
        if (!e.currency().equals("VND") || !e.amount().matches("[1-9][0-9]{0,18}")) return null;
        try {
            long v = Long.parseLong(e.amount());
            return v > 0 ? v : null;
        } catch (NumberFormatException x) {
            return null;
        }
    }

    public static void invalid() {
        throw new PaymentProblem(PaymentProblem.Code.INVALID_REQUEST);
    }
}
