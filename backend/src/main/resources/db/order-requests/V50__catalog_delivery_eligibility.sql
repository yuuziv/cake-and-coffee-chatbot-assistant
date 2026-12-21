ALTER TABLE products
    ADD COLUMN delivery_enabled boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT ck_products_delivery_type CHECK (NOT delivery_enabled OR type = 'MADE_TO_ORDER_DRINK');
