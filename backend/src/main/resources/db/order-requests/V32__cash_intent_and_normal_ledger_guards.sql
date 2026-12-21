-- Payment intent is durable metadata, never a receipt or settlement assertion.
ALTER TABLE order_requests ADD COLUMN intended_payment_method TEXT NOT NULL DEFAULT 'CASH_AT_COUNTER' CHECK(intended_payment_method='CASH_AT_COUNTER');
ALTER TABLE mvp_orders ADD COLUMN intended_payment_method TEXT NOT NULL DEFAULT 'CASH_AT_COUNTER' CHECK(intended_payment_method='CASH_AT_COUNTER');
CREATE FUNCTION mvp_cash_audit_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM mvp_orders o JOIN order_request_staff_memberships m ON m.store_id=o.store_id AND m.user_id=NEW.cashier_id
   JOIN users u ON u.id=m.user_id WHERE o.id=NEW.order_id AND o.total_vnd=NEW.amount_vnd AND m.active AND m.can_cash AND u.status='ACTIVE'
   AND EXISTS(SELECT 1 FROM user_roles ur JOIN role_permissions rp ON rp.role_id=ur.role_id JOIN permissions p ON p.id=rp.permission_id WHERE ur.user_id=m.user_id AND p.code='ORDER_STORE_READ')
   AND EXISTS(SELECT 1 FROM mvp_commands c WHERE c.resource_id=o.id AND c.actor_id=NEW.cashier_id AND c.store_id=o.store_id AND c.operation='CASH')
   AND EXISTS(SELECT 1 FROM audit_events a WHERE a.resource_ref=o.id::text AND a.resource_type='MVP_ORDER' AND a.action='MVP_CASH_RECEIVED' AND a.actor_ref=NEW.cashier_id::text AND a.outcome='SUCCESS'))
 THEN RAISE EXCEPTION 'Cash receipt requires current cashier,command and audit' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_cash_audit_guard AFTER INSERT ON mvp_cash_receipts DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_cash_audit_guard();
CREATE FUNCTION mvp_hold_ledger_guard() RETURNS trigger LANGUAGE plpgsql AS $$ DECLARE held_qty NUMERIC; BEGIN
 SELECT held INTO STRICT held_qty FROM inventory_balances WHERE lot_id=NEW.lot_id;
 IF held_qty<>(SELECT coalesce(sum(quantity),0) FROM mvp_reservations WHERE lot_id=NEW.lot_id AND state='HELD') THEN
 RAISE EXCEPTION 'Normal reservation projection mismatch' USING ERRCODE='23514';END IF;
 IF NEW.state='CONSUMED' AND NOT EXISTS(SELECT 1 FROM mvp_stock_movements m WHERE m.order_id=NEW.order_id AND m.lot_id=NEW.lot_id AND m.kind='CONSUME' AND m.quantity=-NEW.quantity) THEN
 RAISE EXCEPTION 'Consumption requires exact ledger movement' USING ERRCODE='23514';END IF;RETURN NEW;END $$;
CREATE CONSTRAINT TRIGGER mvp_hold_ledger_guard AFTER INSERT OR UPDATE ON mvp_reservations DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION mvp_hold_ledger_guard();
