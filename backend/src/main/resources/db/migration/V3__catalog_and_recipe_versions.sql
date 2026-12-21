CREATE TABLE categories (
    id UUID PRIMARY KEY, name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
    slug VARCHAR(160) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    active BOOLEAN NOT NULL, version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE products (
    id UUID PRIMARY KEY, category_id UUID NOT NULL REFERENCES categories(id) ON DELETE RESTRICT,
    name VARCHAR(160) NOT NULL CHECK (length(btrim(name)) > 0),
    slug VARCHAR(180) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    description VARCHAR(4000) NOT NULL,
    type VARCHAR(32) NOT NULL CHECK (type IN ('MADE_TO_ORDER_DRINK','FINISHED_STOCK_CAKE','SCHEDULED_CUSTOM_CAKE')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT','PUBLISHED','UNPUBLISHED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    change_sequence BIGINT NOT NULL DEFAULT 0 CHECK (change_sequence >= 0),
    created_at TIMESTAMPTZ NOT NULL, updated_at TIMESTAMPTZ NOT NULL,
    created_by UUID NOT NULL REFERENCES users(id), updated_by UUID NOT NULL REFERENCES users(id)
);
CREATE INDEX ix_products_public ON products(category_id, type, name, id) WHERE status='PUBLISHED';
CREATE TABLE product_variants (
    id UUID PRIMARY KEY, product_id UUID NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
    sku VARCHAR(80) NOT NULL UNIQUE CHECK (sku ~ '^[A-Z0-9]+(-[A-Z0-9]+)*$'),
    name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
    price_vnd BIGINT NOT NULL CHECK (price_vnd >= 0), active BOOLEAN NOT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0), created_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX ix_variants_product ON product_variants(product_id);
CREATE TABLE option_groups (
    id UUID PRIMARY KEY, variant_id UUID NOT NULL REFERENCES product_variants(id) ON DELETE RESTRICT,
    name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
    mode VARCHAR(16) NOT NULL CHECK (mode IN ('SINGLE_CHOICE','MULTI_CHOICE','TEXT')),
    min_selections INTEGER NOT NULL CHECK (min_selections >= 0),
    max_selections INTEGER NOT NULL CHECK (max_selections BETWEEN 1 AND 20 AND max_selections >= min_selections),
    max_text_length INTEGER, text_surcharge_vnd BIGINT NOT NULL CHECK (text_surcharge_vnd >= 0),
    active BOOLEAN NOT NULL, sort_order INTEGER NOT NULL CHECK (sort_order >= 0),
    UNIQUE(id,variant_id),
    CHECK (mode='MULTI_CHOICE' OR max_selections=1),
    CHECK ((mode='TEXT' AND max_text_length BETWEEN 1 AND 200) OR (mode<>'TEXT' AND max_text_length IS NULL)),
    CHECK (mode='TEXT' OR text_surcharge_vnd=0)
);
CREATE INDEX ix_groups_variant ON option_groups(variant_id,sort_order,id);
CREATE TABLE option_values (
    id UUID PRIMARY KEY, group_id UUID NOT NULL, variant_id UUID NOT NULL,
    name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0),
    surcharge_vnd BIGINT NOT NULL CHECK (surcharge_vnd >= 0),
    max_quantity INTEGER NOT NULL CHECK (max_quantity BETWEEN 1 AND 20),
    active BOOLEAN NOT NULL, sort_order INTEGER NOT NULL CHECK (sort_order >= 0),
    UNIQUE(id,variant_id), FOREIGN KEY (group_id,variant_id) REFERENCES option_groups(id,variant_id) ON DELETE RESTRICT
);
CREATE INDEX ix_values_group ON option_values(group_id,sort_order,id);
CREATE TABLE option_exclusions (
    id UUID PRIMARY KEY, variant_id UUID NOT NULL REFERENCES product_variants(id),
    first_value_id UUID NOT NULL, second_value_id UUID NOT NULL,
    FOREIGN KEY(first_value_id,variant_id) REFERENCES option_values(id,variant_id) ON DELETE RESTRICT,
    FOREIGN KEY(second_value_id,variant_id) REFERENCES option_values(id,variant_id) ON DELETE RESTRICT,
    CHECK (first_value_id < second_value_id), UNIQUE(variant_id,first_value_id,second_value_id)
);
CREATE TABLE product_images (
    id UUID PRIMARY KEY, product_id UUID NOT NULL REFERENCES products(id) ON DELETE RESTRICT,
    url VARCHAR(1000), storage_key VARCHAR(256), alt_text VARCHAR(240) NOT NULL,
    sort_order INTEGER NOT NULL CHECK (sort_order >= 0), primary_image BOOLEAN NOT NULL, active BOOLEAN NOT NULL,
    CHECK ((url IS NULL) <> (storage_key IS NULL))
);
CREATE UNIQUE INDEX uq_product_primary_image ON product_images(product_id) WHERE active AND primary_image;
CREATE INDEX ix_images_product ON product_images(product_id,sort_order,id);
CREATE TABLE measurement_units (
    id UUID PRIMARY KEY, code VARCHAR(24) NOT NULL UNIQUE CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    name VARCHAR(80) NOT NULL CHECK (length(btrim(name)) > 0),
    dimension VARCHAR(16) NOT NULL CHECK (dimension IN ('MASS','VOLUME','COUNT')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0), created_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE ingredients (
    id UUID PRIMARY KEY, unit_id UUID NOT NULL REFERENCES measurement_units(id) ON DELETE RESTRICT,
    code VARCHAR(40) NOT NULL UNIQUE CHECK (code ~ '^[A-Z][A-Z0-9_]*$'),
    name VARCHAR(120) NOT NULL CHECK (length(btrim(name)) > 0), active BOOLEAN NOT NULL,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0), created_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE recipes (
    id UUID PRIMARY KEY, variant_id UUID NOT NULL UNIQUE REFERENCES product_variants(id) ON DELETE RESTRICT,
    name VARCHAR(160) NOT NULL CHECK (length(btrim(name)) > 0), current_version_id UUID,
    next_number INTEGER NOT NULL DEFAULT 1 CHECK (next_number > 0),
    change_sequence BIGINT NOT NULL DEFAULT 0 CHECK (change_sequence >= 0),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0), created_at TIMESTAMPTZ NOT NULL
);
CREATE TABLE recipe_versions (
    id UUID PRIMARY KEY, recipe_id UUID NOT NULL REFERENCES recipes(id) ON DELETE RESTRICT,
    number INTEGER NOT NULL CHECK (number > 0), status VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT','PUBLISHED')),
    reason VARCHAR(500) NOT NULL CHECK (length(btrim(reason)) > 0),
    change_sequence BIGINT NOT NULL DEFAULT 0 CHECK (change_sequence >= 0),
    created_by UUID NOT NULL REFERENCES users(id), published_by UUID REFERENCES users(id), published_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0), created_at TIMESTAMPTZ NOT NULL,
    UNIQUE(recipe_id,number), UNIQUE(id,recipe_id),
    CHECK ((status='DRAFT' AND published_by IS NULL AND published_at IS NULL) OR
           (status='PUBLISHED' AND published_by IS NOT NULL AND published_at IS NOT NULL))
);
ALTER TABLE recipes ADD CONSTRAINT fk_current_recipe_version FOREIGN KEY(current_version_id,id)
    REFERENCES recipe_versions(id,recipe_id) ON DELETE RESTRICT;
CREATE TABLE recipe_lines (
    id UUID PRIMARY KEY, recipe_version_id UUID NOT NULL REFERENCES recipe_versions(id) ON DELETE RESTRICT,
    ingredient_id UUID NOT NULL REFERENCES ingredients(id) ON DELETE RESTRICT,
    quantity NUMERIC(18,6) NOT NULL CHECK (quantity > 0),
    ingredient_name VARCHAR(120) NOT NULL, unit_code VARCHAR(24) NOT NULL, unit_name VARCHAR(80) NOT NULL,
    UNIQUE(recipe_version_id,ingredient_id)
);
CREATE FUNCTION guard_published_recipe() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME='recipe_versions' THEN
        IF TG_OP='INSERT' THEN
            IF NEW.status<>'DRAFT' THEN RAISE EXCEPTION 'Create a draft before publication' USING ERRCODE='23514'; END IF;
            RETURN NEW;
        END IF;
        IF OLD.status='PUBLISHED' THEN
            RAISE EXCEPTION 'Published recipe version is immutable' USING ERRCODE='23514';
        END IF;
        IF TG_OP='DELETE' THEN RETURN OLD; END IF;
        IF NEW.status='PUBLISHED' AND NOT EXISTS (SELECT 1 FROM recipe_lines WHERE recipe_version_id=NEW.id) THEN
            RAISE EXCEPTION 'Published recipe requires lines' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;
    -- Lock the parent in the same transaction to serialize direct line writes against publication.
    IF TG_OP<>'INSERT' THEN
        PERFORM 1 FROM recipe_versions WHERE id=OLD.recipe_version_id FOR UPDATE;
        IF EXISTS (SELECT 1 FROM recipe_versions WHERE id=OLD.recipe_version_id AND status='PUBLISHED') THEN
            RAISE EXCEPTION 'Published recipe lines are immutable' USING ERRCODE='23514';
        END IF;
    END IF;
    IF TG_OP<>'DELETE' THEN
        PERFORM 1 FROM recipe_versions WHERE id=NEW.recipe_version_id FOR UPDATE;
        IF EXISTS (SELECT 1 FROM recipe_versions WHERE id=NEW.recipe_version_id AND status='PUBLISHED') THEN
            RAISE EXCEPTION 'Published recipe lines are immutable' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    END IF;
    RETURN OLD;
END; $$;
CREATE TRIGGER recipe_version_immutable BEFORE INSERT OR UPDATE OR DELETE ON recipe_versions FOR EACH ROW EXECUTE FUNCTION guard_published_recipe();
CREATE TRIGGER recipe_line_immutable BEFORE INSERT OR UPDATE OR DELETE ON recipe_lines FOR EACH ROW EXECUTE FUNCTION guard_published_recipe();
CREATE FUNCTION guard_current_recipe() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.current_version_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM recipe_versions WHERE id=NEW.current_version_id AND recipe_id=NEW.id AND status='PUBLISHED') THEN
        RAISE EXCEPTION 'Current recipe must be published' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END; $$;
CREATE TRIGGER recipe_current_published BEFORE INSERT OR UPDATE ON recipes FOR EACH ROW EXECUTE FUNCTION guard_current_recipe();
CREATE FUNCTION guard_recipe_truncate() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'Recipe history cannot be truncated' USING ERRCODE='23514'; END; $$;
CREATE TRIGGER recipe_versions_no_truncate BEFORE TRUNCATE ON recipe_versions FOR EACH STATEMENT EXECUTE FUNCTION guard_recipe_truncate();
CREATE TRIGGER recipe_lines_no_truncate BEFORE TRUNCATE ON recipe_lines FOR EACH STATEMENT EXECUTE FUNCTION guard_recipe_truncate();
CREATE INDEX ix_recipe_lines_ingredient ON recipe_lines(ingredient_id);
