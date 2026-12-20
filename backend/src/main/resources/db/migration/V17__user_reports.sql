CREATE TABLE user_reports (
    report_id uuid PRIMARY KEY,
    reporter_id uuid NOT NULL REFERENCES users(user_id),
    category varchar(24) NOT NULL,
    title varchar(120) NOT NULL,
    description text NOT NULL,
    status varchar(24) NOT NULL DEFAULT 'DUE',
    email_expected boolean NOT NULL DEFAULT false,
    email_received_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_by uuid REFERENCES users(user_id),
    version bigint NOT NULL DEFAULT 0,
    CONSTRAINT user_reports_category_check CHECK (category IN ('BUG','CONTENT','ACCOUNT','SUGGESTION','OTHER')),
    CONSTRAINT user_reports_status_check CHECK (status IN ('DUE','IN_PROGRESS','DONE','REJECTED')),
    CONSTRAINT user_reports_title_check CHECK (length(trim(title)) BETWEEN 1 AND 120),
    CONSTRAINT user_reports_description_check CHECK (length(trim(description)) BETWEEN 1 AND 4000),
    CONSTRAINT user_reports_email_check CHECK (email_expected OR email_received_at IS NULL),
    CONSTRAINT user_reports_version_check CHECK (version >= 0)
);
CREATE INDEX idx_user_reports_newest ON user_reports(created_at DESC,report_id DESC);
CREATE INDEX idx_user_reports_owner ON user_reports(reporter_id,created_at DESC,report_id DESC);
CREATE INDEX idx_user_reports_open ON user_reports(created_at DESC,report_id DESC)
    WHERE status IN ('DUE','IN_PROGRESS');
