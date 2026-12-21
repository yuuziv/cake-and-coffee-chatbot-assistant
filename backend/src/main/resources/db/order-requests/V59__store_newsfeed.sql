CREATE TABLE store_news_posts (
  id uuid PRIMARY KEY,
  store_id uuid NOT NULL REFERENCES order_request_single_store(store_id),
  slug text NOT NULL CHECK (length(slug) <= 100 AND slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
  version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
  draft jsonb NOT NULL CHECK (jsonb_typeof(draft) = 'object'),
  published_revision uuid,
  published_at timestamptz,
  visible_until timestamptz,
  scheduled_revision uuid,
  scheduled_at timestamptz,
  scheduled_until timestamptz,
  pin smallint CHECK (pin BETWEEN 1 AND 3),
  archived_at timestamptz,
  ever_published boolean NOT NULL DEFAULT false,
  updated_at timestamptz NOT NULL DEFAULT transaction_timestamp(),
  UNIQUE (store_id, slug),
  CHECK ((published_revision IS NULL) = (published_at IS NULL)),
  CHECK ((scheduled_revision IS NULL) = (scheduled_at IS NULL)),
  CHECK (visible_until IS NULL OR (published_at IS NOT NULL AND visible_until > published_at)),
  CHECK (scheduled_until IS NULL OR (scheduled_at IS NOT NULL AND scheduled_until > scheduled_at)),
  CHECK (archived_at IS NULL OR (published_revision IS NULL AND scheduled_revision IS NULL AND pin IS NULL))
);

CREATE TABLE store_news_revisions (
  id uuid PRIMARY KEY,
  post_id uuid NOT NULL REFERENCES store_news_posts(id),
  seq bigint NOT NULL,
  document jsonb NOT NULL CHECK (jsonb_typeof(document) = 'object'),
  media_ids uuid[] NOT NULL,
  author uuid NOT NULL REFERENCES users(id),
  created_at timestamptz NOT NULL DEFAULT transaction_timestamp(),
  UNIQUE (post_id, seq),
  UNIQUE (post_id, id)
);

ALTER TABLE store_news_posts
  ADD FOREIGN KEY (id, published_revision) REFERENCES store_news_revisions(post_id, id),
  ADD FOREIGN KEY (id, scheduled_revision) REFERENCES store_news_revisions(post_id, id);

CREATE TABLE store_news_media (
  id uuid PRIMARY KEY,
  store_id uuid NOT NULL REFERENCES order_request_single_store(store_id),
  uploaded_by uuid NOT NULL REFERENCES users(id),
  png bytea NOT NULL CHECK (octet_length(png) BETWEEN 1 AND 5242880),
  width integer NOT NULL CHECK (width BETWEEN 1 AND 2048),
  height integer NOT NULL CHECK (height BETWEEN 1 AND 2048),
  credit text NOT NULL CHECK (char_length(credit) <= 180),
  created_at timestamptz NOT NULL DEFAULT transaction_timestamp()
);
CREATE INDEX news_posts_updates ON store_news_posts (store_id, updated_at DESC, id DESC);
CREATE INDEX news_posts_public_time ON store_news_posts (store_id, published_at DESC, id DESC) WHERE published_revision IS NOT NULL;
CREATE INDEX news_posts_schedule ON store_news_posts (store_id, scheduled_at) WHERE scheduled_revision IS NOT NULL;

CREATE VIEW store_news_current_public AS
SELECT p.id, p.store_id, p.slug, p.pin, visible.published_at, r.document, r.media_ids
FROM store_news_posts p
CROSS JOIN LATERAL (
  SELECT CASE WHEN p.scheduled_at <= transaction_timestamp() THEN p.scheduled_revision ELSE p.published_revision END AS revision,
         CASE WHEN p.scheduled_at <= transaction_timestamp() THEN p.scheduled_at ELSE p.published_at END AS published_at,
         CASE WHEN p.scheduled_at <= transaction_timestamp() THEN p.scheduled_until ELSE p.visible_until END AS visible_until
) visible
JOIN store_news_revisions r ON r.post_id = p.id AND r.id = visible.revision
WHERE p.archived_at IS NULL AND (visible.visible_until IS NULL OR visible.visible_until > transaction_timestamp());
CREATE UNIQUE INDEX news_post_pin_rank ON store_news_posts (store_id, pin) WHERE pin IS NOT NULL;
