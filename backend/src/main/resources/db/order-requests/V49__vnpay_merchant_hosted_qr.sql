-- Preserve V46/V48 receipt and payment invariants; one mode per immutable attempt.
-- Existing attempts without this row remain PAY links.
CREATE TABLE mvp_vnpay_hosted_qr (
    order_id UUID PRIMARY KEY REFERENCES mvp_vnpay_attempts(order_id),
    qr_content TEXT CHECK(qr_content IS NULL OR octet_length(qr_content) BETWEEN 1 AND 1024)
);
CREATE FUNCTION mvp_hosted_qr_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP<>'UPDATE' THEN RAISE EXCEPTION 'Hosted QR cannot be deleted' USING ERRCODE='23514'; END IF;
    IF NEW.order_id IS DISTINCT FROM OLD.order_id OR OLD.qr_content IS NOT NULL OR NEW.qr_content IS NULL
    THEN RAISE EXCEPTION 'Hosted QR content is write once' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER mvp_hosted_qr_guard BEFORE UPDATE OR DELETE ON mvp_vnpay_hosted_qr
FOR EACH ROW EXECUTE FUNCTION mvp_hosted_qr_guard();
CREATE TRIGGER mvp_hosted_qr_no_truncate BEFORE TRUNCATE ON mvp_vnpay_hosted_qr
FOR EACH STATEMENT EXECUTE FUNCTION order_request_immutable();

CREATE FUNCTION mvp_hosted_qr_evidence_expiry() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.disposition='APPLIED' AND EXISTS(
        SELECT 1 FROM mvp_vnpay_hosted_qr q JOIN mvp_vnpay_attempts a USING(order_id)
        WHERE q.order_id=NEW.order_id AND NEW.received_at>=a.expires_at)
    THEN RAISE EXCEPTION 'Hosted QR receipt must be within attempt expiry' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END $$;
CREATE CONSTRAINT TRIGGER mvp_hosted_qr_evidence_expiry AFTER INSERT ON mvp_vnpay_evidence
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_hosted_qr_evidence_expiry();
