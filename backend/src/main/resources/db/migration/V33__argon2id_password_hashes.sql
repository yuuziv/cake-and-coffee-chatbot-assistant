-- Forward-only compatibility: preserve all bcrypt hashes; no password/account/session rewriting.
ALTER TABLE users ALTER COLUMN password_hash TYPE VARCHAR(255);
ALTER TABLE users DROP CONSTRAINT ck_users_password_hash;
ALTER TABLE users ADD CONSTRAINT ck_users_password_hash CHECK (
 password_hash ~ '^\{bcrypt\}\$2[aby]\$[0-9]{2}\$[./A-Za-z0-9]{53}$'
 OR password_hash ~ '^\{argon2id\}\$argon2id\$v=19\$m=19456,t=2,p=1\$[A-Za-z0-9+/]{22}\$[A-Za-z0-9+/]{43}$'
);
