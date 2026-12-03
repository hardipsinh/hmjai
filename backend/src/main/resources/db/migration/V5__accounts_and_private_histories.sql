CREATE TABLE app_users (
  id uuid PRIMARY KEY,
  username varchar(64) NOT NULL UNIQUE,
  password_hash varchar(100),
  role varchar(16) NOT NULL CHECK (role IN ('ADMIN','USER','SYSTEM')),
  created_at timestamptz NOT NULL DEFAULT now()
);
-- Reserved, disabled identities. The seed initializer enables only the admin, using an env password.
INSERT INTO app_users(id,username,role) VALUES
 ('00000000-0000-0000-0000-000000000001','__legacy_admin__','ADMIN'),
 ('00000000-0000-0000-0000-000000000002','__integration__','SYSTEM');
ALTER TABLE conversations ADD COLUMN owner_id uuid NOT NULL DEFAULT '00000000-0000-0000-0000-000000000001' REFERENCES app_users(id);
ALTER TABLE conversations ALTER COLUMN owner_id DROP DEFAULT;
CREATE INDEX conversations_owner_updated ON conversations(owner_id,updated_at DESC);
-- The pre-account cache has no trustworthy owner and must not be reused.
DELETE FROM response_cache;
