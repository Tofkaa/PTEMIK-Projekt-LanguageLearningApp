ALTER TABLE dictionary_translations
    ADD COLUMN accepted_meanings jsonb NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE dictionary_translations
    ADD CONSTRAINT dictionary_accepted_meanings_array CHECK (jsonb_typeof(accepted_meanings) = 'array');
