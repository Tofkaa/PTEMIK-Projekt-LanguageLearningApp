SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '45s';
CREATE TABLE dictionary_translations (
    translation_id uuid PRIMARY KEY,
    source_language varchar(64) NOT NULL,
    target_language varchar(64) NOT NULL,
    word_key varchar(100) NOT NULL,
    translation varchar(200),
    translation_version bigint NOT NULL DEFAULT 0,
    origin varchar(16) NOT NULL DEFAULT 'API',
    provider varchar(64),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_owner uuid,
    lease_until timestamptz,
    CONSTRAINT dictionary_key_unique UNIQUE(source_language,target_language,word_key),
    CONSTRAINT dictionary_origin_check CHECK (origin='API' OR origin='ADMIN'),
    CONSTRAINT dictionary_value_check CHECK (translation IS NULL OR length(trim(translation))>0),
    CONSTRAINT dictionary_version_check CHECK (translation_version>=0)
);
ALTER TABLE student_vocabulary ADD COLUMN shared_translation_id uuid REFERENCES dictionary_translations(translation_id) ON DELETE SET NULL;
ALTER TABLE student_vocabulary ADD COLUMN shared_translation_version bigint;
CREATE INDEX idx_vocabulary_shared_translation ON student_vocabulary(shared_translation_id) WHERE shared_translation_id IS NOT NULL;
-- Existing personal meanings deliberately remain unlinked; their provenance is unknown.
CREATE TABLE curriculum_import_receipts (
    token_hash varchar(64) PRIMARY KEY,
    course_id uuid NOT NULL REFERENCES courses(course_id) ON DELETE CASCADE,
    imported_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_curriculum_receipts_course ON curriculum_import_receipts(course_id);

ALTER TABLE lessons ALTER COLUMN language TYPE varchar(64);
