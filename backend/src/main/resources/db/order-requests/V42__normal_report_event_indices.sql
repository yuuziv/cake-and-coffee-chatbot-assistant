-- Read-path indexes only; no history or policy data rewritten.
CREATE INDEX mvp_requests_cancelled_time ON order_requests(store_id,cancelled_at) WHERE cancelled_at IS NOT NULL;
CREATE INDEX mvp_waste_store_created ON mvp_waste_requests(store_id,created_at,id);
CREATE INDEX mvp_reviews_store_order ON mvp_exception_reviews(store_id,order_id,created_at);
