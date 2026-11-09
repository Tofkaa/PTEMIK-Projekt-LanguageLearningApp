SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';
ALTER TABLE student_vocabulary ADD COLUMN manually_added boolean NOT NULL DEFAULT false;
ALTER TABLE student_vocabulary ADD COLUMN personal_meaning boolean NOT NULL DEFAULT false;
ALTER TABLE student_vocabulary ADD COLUMN content_version bigint NOT NULL DEFAULT 0;
CREATE INDEX idx_vocabulary_manual_owner ON student_vocabulary(user_id) WHERE manually_added;
CREATE TABLE vocabulary_daily_budgets (
    user_id uuid PRIMARY KEY REFERENCES users(user_id) ON DELETE CASCADE,
    budget_day date NOT NULL,
    cards_created integer NOT NULL DEFAULT 0 CHECK(cards_created BETWEEN 0 AND 100),
    personal_xp integer NOT NULL DEFAULT 0 CHECK(personal_xp BETWEEN 0 AND 50)
);
