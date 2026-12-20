create table totp_factors (
    user_id uuid primary key references users(user_id) on delete cascade,
    encrypted_secret bytea not null,
    last_counter bigint not null
);

create table totp_enrollments (
    user_id uuid primary key references users(user_id) on delete cascade,
    encrypted_secret bytea not null,
    session_id uuid not null references refresh_tokens(refresh_token_id) on delete cascade,
    expires_at timestamptz not null
);
create index idx_totp_enrollment_session on totp_enrollments(session_id);
create index idx_totp_enrollment_expiry on totp_enrollments(expires_at, user_id);

create table totp_login_challenges (
    token_hash varchar(64) primary key,
    user_id uuid not null references totp_factors(user_id) on delete cascade,
    expires_at timestamptz not null,
    attempts_left integer not null check (attempts_left between 0 and 5),
    remember_session boolean not null,
    provider varchar(16),
    provider_subject varchar(255),
    constraint totp_provider_binding check ((provider is null) = (provider_subject is null))
);
create index idx_totp_challenge_owner on totp_login_challenges(user_id);
create index idx_totp_challenge_expiry on totp_login_challenges(expires_at, token_hash);

create table totp_recovery_codes (
    user_id uuid not null references totp_factors(user_id) on delete cascade,
    code_hash varchar(64) not null,
    primary key (user_id, code_hash)
);

create table totp_trusted_devices (
    device_id uuid primary key,
    user_id uuid not null references totp_factors(user_id) on delete cascade,
    token_hash varchar(64) unique not null,
    created_at timestamptz not null,
    expires_at timestamptz not null
);
create index idx_totp_device_owner on totp_trusted_devices(user_id, created_at);
create index idx_totp_device_expiry on totp_trusted_devices(expires_at, device_id);

alter table mail_outbox drop constraint mail_outbox_kind_check;
alter table mail_outbox add constraint mail_outbox_kind_check check (kind in (
    'VERIFICATION', 'PASSWORD_RESET', 'ACCOUNT_DELETION', 'EMAIL_CHANGE_OTP',
    'EMAIL_CHANGE_NOTICE', 'OAUTH_LINK_OTP', 'OAUTH_LINK_NOTICE', 'TOTP_NOTICE'
));
