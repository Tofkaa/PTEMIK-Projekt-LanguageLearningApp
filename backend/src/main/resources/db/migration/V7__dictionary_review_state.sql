SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';
ALTER TABLE dictionary_translations ADD COLUMN invalidated boolean NOT NULL DEFAULT false;
