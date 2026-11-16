ALTER TABLE student_vocabulary
    ADD COLUMN personal_accepted_meanings jsonb NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE student_vocabulary
    ADD CONSTRAINT personal_vocabulary_meanings_array CHECK (jsonb_typeof(personal_accepted_meanings) = 'array');
