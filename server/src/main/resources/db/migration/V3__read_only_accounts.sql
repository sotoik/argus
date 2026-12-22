-- For the public demo account: it can look at everything it owns and change nothing.
ALTER TABLE users ADD COLUMN read_only BOOLEAN NOT NULL DEFAULT false;
