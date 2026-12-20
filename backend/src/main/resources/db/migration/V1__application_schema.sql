-- Immutable starting schema for new databases; existing R24 databases require contract-checked adoption.
SET LOCAL search_path = public;
SET LOCAL check_function_bodies = false;

CREATE FUNCTION public.expiry_assignment_refresh_v1() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
begin
    update assignment_sessions set started_at=started_at where assignment_id=new.assignment_id and finished_at is null;
    return new;
end $$;

CREATE FUNCTION public.expiry_classroom_refresh_v1() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
begin
    update assignment_sessions s set started_at=s.started_at from classroom_assignments a
        where s.assignment_id=a.assignment_id and a.classroom_id=new.classroom_id and s.finished_at is null;
    return new;
end $$;

CREATE FUNCTION public.expiry_session_due_v1() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
declare a classroom_assignments%rowtype; minutes integer; until_at timestamptz;
begin
    select * into a from classroom_assignments where assignment_id=new.assignment_id;
    new.expiry_due_at := null;
    if new.finished_at is null and new.allocated_exercise_ids is not null
       and a.is_active and not a.allow_latesubmission
       and exists(select 1 from classrooms where classroom_id=a.classroom_id and is_active) then
        if new.timing_initialized then
            minutes := new.effective_time_limit_minutes; until_at := new.effective_available_until;
        else
            minutes := case when a.time_limit_minutes>0 then a.time_limit_minutes else null end;
            until_at := a.available_until;
        end if;
        new.expiry_due_at := least(until_at, new.started_at + minutes * interval '1 minute');
    end if;
    return new;
end $$;

CREATE TABLE public.account_deletion_tokens (
    requests_in_window integer NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    last_requested_at timestamp(6) with time zone NOT NULL,
    rate_window_start timestamp(6) with time zone NOT NULL,
    user_id uuid NOT NULL,
    account_fingerprint character varying(64) NOT NULL,
    token_hash character varying(64),
    session_hash character varying(128) NOT NULL
);

CREATE TABLE public.achievements (
    is_active boolean NOT NULL,
    achievement_id uuid NOT NULL,
    description text,
    icon_url text,
    name character varying(255) NOT NULL,
    criteria jsonb
);

CREATE TABLE public.admin_logs (
    logged_at timestamp(6) with time zone NOT NULL,
    admin_id uuid NOT NULL,
    log_id uuid NOT NULL,
    target_classroom_id uuid,
    target_lesson_id uuid,
    target_user_id uuid,
    action_type character varying(100),
    details text
);

CREATE TABLE public.assignment_accommodations (
    extra_minutes integer NOT NULL,
    unlimited boolean NOT NULL,
    available_until_override timestamp(6) with time zone,
    assignment_id uuid NOT NULL,
    id uuid NOT NULL,
    user_id uuid NOT NULL
);

CREATE TABLE public.assignment_exercises (
    assignment_id uuid NOT NULL,
    exercise_id uuid NOT NULL
);

CREATE TABLE public.assignment_sessions (
    effective_time_limit_minutes integer,
    final_score integer,
    is_graded boolean DEFAULT false,
    teacher_score integer,
    timing_initialized boolean DEFAULT false NOT NULL,
    draft_revision bigint DEFAULT 0 NOT NULL,
    draft_saved_at timestamp(6) with time zone,
    effective_available_until timestamp(6) with time zone,
    finished_at timestamp(6) with time zone,
    started_at timestamp(6) with time zone NOT NULL,
    assignment_id uuid NOT NULL,
    session_id uuid NOT NULL,
    user_id uuid NOT NULL,
    allocated_exercise_ids text,
    draft_state text,
    raw_answers text,
    teacher_comment text,
    expiry_due_at timestamp with time zone,
    expiry_retry_at timestamp with time zone DEFAULT '-infinity'::timestamp with time zone NOT NULL,
    expiry_token uuid
);

CREATE TABLE public.challenges (
    completed_at timestamp(6) with time zone,
    end_time timestamp(6) with time zone,
    start_time timestamp(6) with time zone,
    challenge_id uuid NOT NULL,
    challenger_id uuid NOT NULL,
    lesson_id uuid NOT NULL,
    opponent_id uuid NOT NULL,
    winner_id uuid,
    status character varying(50) NOT NULL,
    target_difficulty character varying(50),
    expiry_retry_at timestamp with time zone DEFAULT '-infinity'::timestamp with time zone NOT NULL,
    expiry_token uuid,
    CONSTRAINT challenges_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying, 'COMPLETED'::character varying, 'DECLINED'::character varying, 'EXPIRED'::character varying])::text[])))
);

CREATE TABLE public.classroom_assignments (
    allow_dictionary boolean NOT NULL,
    allow_latesubmission boolean NOT NULL,
    allow_retries boolean NOT NULL,
    has_feedback boolean NOT NULL,
    is_active boolean NOT NULL,
    is_randomized boolean NOT NULL,
    is_test boolean NOT NULL,
    max_attempts integer,
    question_count integer,
    time_limit_minutes integer,
    available_from timestamp(6) with time zone,
    available_until timestamp(6) with time zone,
    created_at timestamp(6) with time zone NOT NULL,
    assignment_id uuid NOT NULL,
    classroom_id uuid NOT NULL,
    generation_mode character varying(20),
    description text,
    title character varying(255) NOT NULL
);

CREATE TABLE public.classroom_members (
    joined_at timestamp(6) with time zone NOT NULL,
    classroom_id uuid NOT NULL,
    classroom_member_id uuid NOT NULL,
    user_id uuid NOT NULL,
    status character varying(20) NOT NULL,
    CONSTRAINT classroom_members_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACCEPTED'::character varying, 'REJECTED'::character varying])::text[])))
);

CREATE TABLE public.classrooms (
    is_active boolean NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    invite_code character varying(10) NOT NULL,
    classroom_id uuid NOT NULL,
    course_id uuid NOT NULL,
    teacher_id uuid NOT NULL,
    description text,
    name character varying(255) NOT NULL
);

CREATE TABLE public.courses (
    is_active boolean NOT NULL,
    language_code character varying(10) NOT NULL,
    course_id uuid NOT NULL,
    language_name character varying(50) NOT NULL,
    flag_url text
);

CREATE TABLE public.dynamic_practice_attempts (
    completed_at timestamp(6) with time zone,
    started_at timestamp(6) with time zone NOT NULL,
    attempt_id uuid NOT NULL,
    course_id uuid NOT NULL,
    user_id uuid NOT NULL,
    accepted_answers jsonb NOT NULL,
    questions jsonb NOT NULL,
    result jsonb
);

CREATE TABLE public.email_change_tokens (
    failed_attempts integer DEFAULT 0 NOT NULL,
    otp_code character varying(6) NOT NULL,
    expiry_date timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    new_email character varying(255) NOT NULL
);

CREATE TABLE public.exercises (
    is_active boolean NOT NULL,
    exercise_id uuid NOT NULL,
    lesson_id uuid NOT NULL,
    difficulty character varying(50) NOT NULL,
    type character varying(50) NOT NULL,
    audio_url text,
    image_url text,
    content jsonb,
    correct_answer jsonb
);

CREATE TABLE public.friendships (
    created_at timestamp(6) with time zone NOT NULL,
    friend_id uuid NOT NULL,
    friendship_id uuid NOT NULL,
    user_id uuid NOT NULL,
    status character varying(20) NOT NULL,
    CONSTRAINT ck_r36_friend_not_self CHECK ((user_id <> friend_id)),
    CONSTRAINT friendships_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACCEPTED'::character varying])::text[])))
);

CREATE TABLE public.invitation_links (
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone,
    revoked_at timestamp(6) with time zone,
    updated_at timestamp(6) with time zone,
    kind character varying(12) NOT NULL,
    classroom_id uuid,
    invitation_id uuid NOT NULL,
    owner_id uuid NOT NULL,
    token character varying(43),
    scope_key character varying(100) NOT NULL
);

CREATE TABLE public.lesson_attempts (
    challenge_guarded boolean DEFAULT true NOT NULL,
    manual_practice boolean NOT NULL,
    started_at timestamp(6) with time zone,
    attempt_id uuid NOT NULL,
    challenge_id uuid,
    lesson_lesson_id uuid NOT NULL,
    user_user_id uuid NOT NULL,
    difficulty character varying(255) NOT NULL,
    exercise_ids jsonb NOT NULL,
    exercise_snapshot jsonb NOT NULL,
    submission_result jsonb
);

CREATE TABLE public.lesson_topics (
    is_active boolean NOT NULL,
    course_id uuid NOT NULL,
    topic_id uuid NOT NULL,
    description text,
    name character varying(255) NOT NULL
);

CREATE TABLE public.lessons (
    is_active boolean NOT NULL,
    order_index integer,
    language character varying(10),
    lesson_id uuid NOT NULL,
    topic_id uuid NOT NULL,
    description text,
    title character varying(255) NOT NULL
);

CREATE TABLE public.mail_outbox (
    attempts integer NOT NULL,
    completed_at timestamp(6) with time zone,
    created_at timestamp(6) with time zone NOT NULL,
    expires_at timestamp(6) with time zone NOT NULL,
    lease_until timestamp(6) with time zone,
    next_attempt_at timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    lease_token uuid,
    state character varying(16) NOT NULL,
    user_id uuid NOT NULL,
    kind character varying(32) NOT NULL,
    last_failure character varying(32),
    dedup_key character varying(64) NOT NULL,
    key_id character varying(64) NOT NULL,
    encrypted_payload bytea,
    CONSTRAINT mail_outbox_kind_check CHECK (((kind)::text = ANY ((ARRAY['VERIFICATION'::character varying, 'PASSWORD_RESET'::character varying, 'ACCOUNT_DELETION'::character varying, 'EMAIL_CHANGE_OTP'::character varying, 'EMAIL_CHANGE_NOTICE'::character varying, 'OAUTH_LINK_OTP'::character varying, 'OAUTH_LINK_NOTICE'::character varying])::text[]))),
    CONSTRAINT mail_outbox_state_check CHECK (((state)::text = ANY ((ARRAY['PENDING'::character varying, 'SENDING'::character varying, 'RETRY'::character varying, 'ACCEPTED'::character varying, 'EXPIRED'::character varying, 'CANCELLED'::character varying, 'FAILED'::character varying])::text[])))
);

CREATE TABLE public.media_deletion_tasks (
    attempts integer NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    lease_until timestamp(6) with time zone,
    next_attempt_at timestamp(6) with time zone NOT NULL,
    lease_token uuid,
    public_id character varying(255) NOT NULL
);

CREATE TABLE public.oauth_identities (
    linked_at timestamp(6) with time zone NOT NULL,
    id uuid NOT NULL,
    user_id uuid NOT NULL,
    provider character varying(20) NOT NULL,
    subject character varying(255) NOT NULL,
    CONSTRAINT oauth_identities_provider_check CHECK (((provider)::text = ANY ((ARRAY['LOCAL'::character varying, 'GOOGLE'::character varying, 'DISCORD'::character varying])::text[])))
);

CREATE TABLE public.oauth_link_intents (
    failed_attempts integer NOT NULL,
    requests_in_window integer NOT NULL,
    confirmed_at timestamp(6) with time zone,
    expires_at timestamp(6) with time zone NOT NULL,
    last_requested_at timestamp(6) with time zone,
    rate_window_start timestamp(6) with time zone,
    request_id uuid NOT NULL,
    session_id uuid NOT NULL,
    user_id uuid NOT NULL,
    provider character varying(20) NOT NULL,
    authorization_hash character varying(64),
    code_hash character varying(64),
    confirmation_hash character varying(64),
    fingerprint character varying(64) NOT NULL,
    session_hash character varying(64) NOT NULL,
    state_hash character varying(64),
    provider_email character varying(254),
    provider_subject character varying(255),
    CONSTRAINT oauth_link_intents_provider_check CHECK (((provider)::text = ANY ((ARRAY['LOCAL'::character varying, 'GOOGLE'::character varying, 'DISCORD'::character varying])::text[])))
);

CREATE TABLE public.password_reset_tokens (
    created_at timestamp(6) with time zone NOT NULL,
    expiry_date timestamp(6) with time zone NOT NULL,
    token_id uuid NOT NULL,
    user_id uuid NOT NULL,
    token character varying(255) NOT NULL
);

CREATE TABLE public.progress (
    highest_score integer,
    is_completed boolean,
    completed_at timestamp(6) with time zone,
    last_attempt_at timestamp(6) with time zone,
    lesson_id uuid NOT NULL,
    progress_id uuid NOT NULL,
    user_id uuid NOT NULL,
    completed_difficulty character varying(50)
);

CREATE TABLE public.refresh_tokens (
    created_at timestamp(6) with time zone NOT NULL,
    expiry_date timestamp(6) with time zone NOT NULL,
    refresh_token_id uuid NOT NULL,
    user_id uuid NOT NULL,
    token_hash character varying(255) NOT NULL
);

CREATE TABLE public.request_budgets (
    next_at bigint NOT NULL,
    bucket_key character varying(64) NOT NULL
);

CREATE TABLE public.results (
    challenge_guarded boolean DEFAULT true NOT NULL,
    correct_answers_count integer,
    is_challenge_result boolean,
    is_test_result boolean,
    manual_practice boolean DEFAULT false NOT NULL,
    score integer,
    time_taken integer,
    total_questions_count integer,
    submitted_at timestamp(6) with time zone,
    challenge_id uuid,
    lesson_id uuid NOT NULL,
    result_id uuid NOT NULL,
    user_id uuid NOT NULL,
    difficulty character varying(50)
);

CREATE TABLE public.student_vocabulary (
    srs_level integer NOT NULL,
    first_seen_at timestamp(6) with time zone NOT NULL,
    last_practiced_at timestamp(6) with time zone,
    next_practice_at timestamp(6) with time zone NOT NULL,
    course_id uuid NOT NULL,
    user_id uuid NOT NULL,
    vocabulary_id uuid NOT NULL,
    source character varying(50),
    word character varying(100) NOT NULL,
    translation character varying(200) NOT NULL
);

CREATE TABLE public.user_achievements (
    feedback_enabled boolean DEFAULT false NOT NULL,
    achieved_at timestamp(6) with time zone NOT NULL,
    presented_at timestamp(6) with time zone,
    read_at timestamp(6) with time zone,
    achievement_id uuid NOT NULL,
    user_achievement_id uuid NOT NULL,
    user_id uuid NOT NULL
);

CREATE TABLE public.users (
    is_active boolean NOT NULL,
    is_verified boolean NOT NULL,
    last_activity_date date,
    streak integer NOT NULL,
    user_tag character varying(4),
    xp integer NOT NULL,
    active_course_revision bigint DEFAULT 0 NOT NULL,
    created_at timestamp(6) with time zone NOT NULL,
    last_login timestamp(6) with time zone,
    row_version bigint DEFAULT 0 NOT NULL,
    terms_accepted_at timestamp(6) with time zone,
    friend_code character varying(10),
    active_course_id uuid,
    last_course_intent_id uuid,
    user_id uuid NOT NULL,
    auth_provider character varying(20) NOT NULL,
    preferred_difficulty character varying(20) NOT NULL,
    role character varying(50) NOT NULL,
    email character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    password_hash character varying(255),
    profile_picture_url text,
    provider_id character varying(255),
    CONSTRAINT users_auth_provider_check CHECK (((auth_provider)::text = ANY ((ARRAY['LOCAL'::character varying, 'GOOGLE'::character varying, 'DISCORD'::character varying])::text[]))),
    CONSTRAINT users_preferred_difficulty_check CHECK (((preferred_difficulty)::text = ANY ((ARRAY['EASY'::character varying, 'MEDIUM'::character varying, 'HARD'::character varying, 'DYNAMIC'::character varying])::text[]))),
    CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['STUDENT'::character varying, 'TEACHER'::character varying, 'ADMIN'::character varying, 'DELETED'::character varying])::text[])))
);

CREATE TABLE public.verification_tokens (
    created_at timestamp(6) with time zone NOT NULL,
    expiry_date timestamp(6) with time zone NOT NULL,
    token_id uuid NOT NULL,
    user_id uuid NOT NULL,
    token character varying(255) NOT NULL
);

ALTER TABLE ONLY public.account_deletion_tokens
    ADD CONSTRAINT account_deletion_tokens_pkey PRIMARY KEY (user_id);

ALTER TABLE ONLY public.achievements
    ADD CONSTRAINT achievements_pkey PRIMARY KEY (achievement_id);

ALTER TABLE ONLY public.admin_logs
    ADD CONSTRAINT admin_logs_pkey PRIMARY KEY (log_id);

ALTER TABLE ONLY public.assignment_accommodations
    ADD CONSTRAINT assignment_accommodations_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.assignment_sessions
    ADD CONSTRAINT assignment_sessions_pkey PRIMARY KEY (session_id);

ALTER TABLE ONLY public.challenges
    ADD CONSTRAINT challenges_pkey PRIMARY KEY (challenge_id);

ALTER TABLE ONLY public.classroom_assignments
    ADD CONSTRAINT classroom_assignments_pkey PRIMARY KEY (assignment_id);

ALTER TABLE ONLY public.classroom_members
    ADD CONSTRAINT classroom_members_classroom_id_user_id_key UNIQUE (classroom_id, user_id);

ALTER TABLE ONLY public.classroom_members
    ADD CONSTRAINT classroom_members_pkey PRIMARY KEY (classroom_member_id);

ALTER TABLE ONLY public.classrooms
    ADD CONSTRAINT classrooms_invite_code_key UNIQUE (invite_code);

ALTER TABLE ONLY public.classrooms
    ADD CONSTRAINT classrooms_pkey PRIMARY KEY (classroom_id);

ALTER TABLE ONLY public.courses
    ADD CONSTRAINT courses_language_code_key UNIQUE (language_code);

ALTER TABLE ONLY public.courses
    ADD CONSTRAINT courses_pkey PRIMARY KEY (course_id);

ALTER TABLE ONLY public.dynamic_practice_attempts
    ADD CONSTRAINT dynamic_practice_attempts_pkey PRIMARY KEY (attempt_id);

ALTER TABLE ONLY public.email_change_tokens
    ADD CONSTRAINT email_change_tokens_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.email_change_tokens
    ADD CONSTRAINT email_change_tokens_user_id_key UNIQUE (user_id);

ALTER TABLE ONLY public.exercises
    ADD CONSTRAINT exercises_pkey PRIMARY KEY (exercise_id);

ALTER TABLE ONLY public.friendships
    ADD CONSTRAINT friendships_pkey PRIMARY KEY (friendship_id);

ALTER TABLE ONLY public.invitation_links
    ADD CONSTRAINT invitation_links_pkey PRIMARY KEY (invitation_id);

ALTER TABLE ONLY public.invitation_links
    ADD CONSTRAINT invitation_links_scope_key_key UNIQUE (scope_key);

ALTER TABLE ONLY public.invitation_links
    ADD CONSTRAINT invitation_links_token_key UNIQUE (token);

ALTER TABLE ONLY public.lesson_attempts
    ADD CONSTRAINT lesson_attempts_pkey PRIMARY KEY (attempt_id);

ALTER TABLE ONLY public.lesson_topics
    ADD CONSTRAINT lesson_topics_pkey PRIMARY KEY (topic_id);

ALTER TABLE ONLY public.lessons
    ADD CONSTRAINT lessons_pkey PRIMARY KEY (lesson_id);

ALTER TABLE ONLY public.mail_outbox
    ADD CONSTRAINT mail_outbox_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.media_deletion_tasks
    ADD CONSTRAINT media_deletion_tasks_pkey PRIMARY KEY (public_id);

ALTER TABLE ONLY public.oauth_identities
    ADD CONSTRAINT oauth_identities_pkey PRIMARY KEY (id);

ALTER TABLE ONLY public.oauth_link_intents
    ADD CONSTRAINT oauth_link_intents_authorization_hash_key UNIQUE (authorization_hash);

ALTER TABLE ONLY public.oauth_link_intents
    ADD CONSTRAINT oauth_link_intents_confirmation_hash_key UNIQUE (confirmation_hash);

ALTER TABLE ONLY public.oauth_link_intents
    ADD CONSTRAINT oauth_link_intents_pkey PRIMARY KEY (user_id);

ALTER TABLE ONLY public.oauth_link_intents
    ADD CONSTRAINT oauth_link_intents_request_id_key UNIQUE (request_id);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (token_id);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_token_key UNIQUE (token);

ALTER TABLE ONLY public.progress
    ADD CONSTRAINT progress_pkey PRIMARY KEY (progress_id);

ALTER TABLE ONLY public.refresh_tokens
    ADD CONSTRAINT refresh_tokens_pkey PRIMARY KEY (refresh_token_id);

ALTER TABLE ONLY public.request_budgets
    ADD CONSTRAINT request_budgets_pkey PRIMARY KEY (bucket_key);

ALTER TABLE ONLY public.results
    ADD CONSTRAINT results_pkey PRIMARY KEY (result_id);

ALTER TABLE ONLY public.student_vocabulary
    ADD CONSTRAINT student_vocabulary_pkey PRIMARY KEY (vocabulary_id);

ALTER TABLE ONLY public.assignment_accommodations
    ADD CONSTRAINT uk_assignment_accommodation UNIQUE (assignment_id, user_id);

ALTER TABLE ONLY public.oauth_identities
    ADD CONSTRAINT uk_oauth_provider_subject UNIQUE (provider, subject);

ALTER TABLE ONLY public.oauth_identities
    ADD CONSTRAINT uk_oauth_user_provider UNIQUE (user_id, provider);

ALTER TABLE ONLY public.student_vocabulary
    ADD CONSTRAINT uk_vocab_user_course_word UNIQUE (user_id, course_id, word);

ALTER TABLE ONLY public.mail_outbox
    ADD CONSTRAINT uq_mail_intent UNIQUE (dedup_key);

ALTER TABLE ONLY public.user_achievements
    ADD CONSTRAINT user_achievements_pkey PRIMARY KEY (user_achievement_id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_email_key UNIQUE (email);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_friend_code_key UNIQUE (friend_code);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (user_id);

ALTER TABLE ONLY public.verification_tokens
    ADD CONSTRAINT verification_tokens_pkey PRIMARY KEY (token_id);

ALTER TABLE ONLY public.verification_tokens
    ADD CONSTRAINT verification_tokens_token_key UNIQUE (token);

CREATE INDEX idx_assignments_classroom_created ON public.classroom_assignments USING btree (classroom_id, created_at DESC);

CREATE INDEX idx_awards_user_achievement ON public.user_achievements USING btree (user_id, achievement_id);

CREATE INDEX idx_challenges_challenger_status ON public.challenges USING btree (challenger_id, status);

CREATE INDEX idx_challenges_expiry_due ON public.challenges USING btree (end_time, challenge_id) WHERE (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying])::text[])) AND (end_time IS NOT NULL));

CREATE INDEX idx_challenges_expiry_ready ON public.challenges USING btree (GREATEST(end_time, expiry_retry_at), challenge_id) WHERE (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying])::text[])) AND (end_time IS NOT NULL));

CREATE INDEX idx_challenges_opponent_status ON public.challenges USING btree (opponent_id, status);

CREATE INDEX idx_challenges_status_end ON public.challenges USING btree (status, end_time);

CREATE INDEX idx_classrooms_teacher ON public.classrooms USING btree (teacher_id, classroom_id);

CREATE INDEX idx_deletion_expiry_cleanup ON public.account_deletion_tokens USING btree (expires_at, user_id);

CREATE INDEX idx_dynamic_attempt_owner_course ON public.dynamic_practice_attempts USING btree (user_id, course_id, completed_at);

CREATE INDEX idx_email_change_expiry_cleanup ON public.email_change_tokens USING btree (expiry_date, id);

CREATE INDEX idx_friends_receiver_status ON public.friendships USING btree (friend_id, status, user_id);

CREATE INDEX idx_friends_sender_status ON public.friendships USING btree (user_id, status, friend_id);

CREATE INDEX idx_mail_lease ON public.mail_outbox USING btree (state, lease_until, id);

CREATE INDEX idx_mail_owner ON public.mail_outbox USING btree (user_id, created_at, id);

CREATE INDEX idx_mail_ready ON public.mail_outbox USING btree (state, next_attempt_at, id);

CREATE INDEX idx_mail_retention ON public.mail_outbox USING btree (completed_at, id);

CREATE INDEX idx_media_cleanup_due ON public.media_deletion_tasks USING btree (next_attempt_at, lease_until);

CREATE INDEX idx_members_user_status_room ON public.classroom_members USING btree (user_id, status, classroom_id);

CREATE INDEX idx_oauth_link_expiry_cleanup ON public.oauth_link_intents USING btree (expires_at, user_id);

CREATE INDEX idx_progress_user_lesson_level ON public.progress USING btree (user_id, lesson_id, completed_difficulty);

CREATE INDEX idx_r24_challenger_time ON public.challenges USING btree (challenger_id, COALESCE(end_time, start_time, '1970-01-01 00:00:00+00'::timestamp with time zone), challenge_id);

CREATE INDEX idx_r24_exercises_id ON public.exercises USING btree (lesson_id, exercise_id);

CREATE INDEX idx_r24_lessons_order ON public.lessons USING btree (topic_id, COALESCE(order_index, 0), lesson_id);

CREATE INDEX idx_r24_logs_time ON public.admin_logs USING btree (logged_at, log_id);

CREATE INDEX idx_r24_opponent_time ON public.challenges USING btree (opponent_id, COALESCE(end_time, start_time, '1970-01-01 00:00:00+00'::timestamp with time zone), challenge_id);

CREATE INDEX idx_r24_rooms_name ON public.classrooms USING btree (lower((name)::text), classroom_id);

CREATE INDEX idx_r24_sessions_time ON public.assignment_sessions USING btree (assignment_id, started_at, session_id) WHERE (finished_at IS NOT NULL);

CREATE INDEX idx_r24_topics_name ON public.lesson_topics USING btree (lower((name)::text), topic_id);

CREATE INDEX idx_r24_users_name ON public.users USING btree (lower((name)::text), user_id);

CREATE INDEX idx_r24_vocab_due ON public.student_vocabulary USING btree (user_id, course_id, COALESCE(next_practice_at, '1970-01-01 00:00:00+00'::timestamp with time zone), vocabulary_id);

CREATE INDEX idx_refresh_expiry_cleanup ON public.refresh_tokens USING btree (expiry_date, refresh_token_id);

CREATE INDEX idx_refresh_token_hash ON public.refresh_tokens USING btree (token_hash);

CREATE INDEX idx_refresh_user ON public.refresh_tokens USING btree (user_id);

CREATE INDEX idx_request_budget_due ON public.request_budgets USING btree (next_at);

CREATE INDEX idx_reset_expiry_cleanup ON public.password_reset_tokens USING btree (expiry_date, token_id);

CREATE INDEX idx_results_challenge_user ON public.results USING btree (challenge_id, user_id);

CREATE INDEX idx_results_user_lesson ON public.results USING btree (user_id, lesson_id);

CREATE INDEX idx_results_user_submitted ON public.results USING btree (user_id, submitted_at DESC);

CREATE INDEX idx_sessions_assignment_started ON public.assignment_sessions USING btree (assignment_id, started_at DESC);

CREATE INDEX idx_sessions_assignment_user ON public.assignment_sessions USING btree (assignment_id, user_id);

CREATE INDEX idx_sessions_expiry_due ON public.assignment_sessions USING btree (expiry_due_at, session_id) WHERE (expiry_due_at IS NOT NULL);

CREATE INDEX idx_sessions_expiry_ready ON public.assignment_sessions USING btree (GREATEST(expiry_due_at, expiry_retry_at), session_id) WHERE (expiry_due_at IS NOT NULL);

CREATE INDEX idx_sessions_user_graded ON public.assignment_sessions USING btree (user_id, is_graded, started_at DESC);

CREATE INDEX idx_verification_expiry_cleanup ON public.verification_tokens USING btree (expiry_date, token_id);

CREATE INDEX idx_vocab_user_course_due ON public.student_vocabulary USING btree (user_id, course_id, next_practice_at);

CREATE UNIQUE INDEX uk_r09_attempt_participant ON public.lesson_attempts USING btree (challenge_id, user_user_id) WHERE ((challenge_id IS NOT NULL) AND challenge_guarded);

CREATE UNIQUE INDEX uk_r09_result_participant ON public.results USING btree (challenge_id, user_id) WHERE ((challenge_id IS NOT NULL) AND challenge_guarded);

CREATE UNIQUE INDEX uk_r16_email_key ON public.users USING btree (lower(btrim((email)::text)));

CREATE UNIQUE INDEX uk_r16_name_tag ON public.users USING btree (btrim((name)::text), user_tag) WHERE (((role)::text <> 'DELETED'::text) AND ((password_hash)::text IS DISTINCT FROM 'DELETED'::text));

CREATE UNIQUE INDEX uk_r36_friend_pair ON public.friendships USING btree (LEAST(user_id, friend_id), GREATEST(user_id, friend_id));

CREATE UNIQUE INDEX uk_r36_progress_level ON public.progress USING btree (user_id, lesson_id, completed_difficulty) NULLS NOT DISTINCT;

CREATE UNIQUE INDEX uk_r36_user_achievement ON public.user_achievements USING btree (user_id, achievement_id);

CREATE UNIQUE INDEX uk_r36_vocab_key ON public.student_vocabulary USING btree (user_id, course_id, NORMALIZE(lower(btrim((word)::text)), NFC));

CREATE TRIGGER expiry_assignment_v1 AFTER UPDATE OF time_limit_minutes, available_until, allow_latesubmission, is_active, classroom_id ON public.classroom_assignments FOR EACH ROW WHEN ((((((old.time_limit_minutes IS DISTINCT FROM new.time_limit_minutes) OR (old.available_until IS DISTINCT FROM new.available_until)) OR (old.allow_latesubmission IS DISTINCT FROM new.allow_latesubmission)) OR (old.is_active IS DISTINCT FROM new.is_active)) OR (old.classroom_id IS DISTINCT FROM new.classroom_id))) EXECUTE FUNCTION public.expiry_assignment_refresh_v1();

CREATE TRIGGER expiry_classroom_v1 AFTER UPDATE OF is_active ON public.classrooms FOR EACH ROW WHEN ((old.is_active IS DISTINCT FROM new.is_active)) EXECUTE FUNCTION public.expiry_classroom_refresh_v1();

CREATE TRIGGER expiry_session_v1 BEFORE INSERT OR UPDATE OF assignment_id, started_at, finished_at, allocated_exercise_ids, timing_initialized, effective_time_limit_minutes, effective_available_until ON public.assignment_sessions FOR EACH ROW EXECUTE FUNCTION public.expiry_session_due_v1();

ALTER TABLE ONLY public.lesson_attempts
    ADD CONSTRAINT fk12h6mkcgxfrnvubltugdg4wqm FOREIGN KEY (lesson_lesson_id) REFERENCES public.lessons(lesson_id);

ALTER TABLE ONLY public.refresh_tokens
    ADD CONSTRAINT fk1lih5y2npsf8u5o3vhdb9y0os FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.invitation_links
    ADD CONSTRAINT fk20eg3lqeefvn7qy3kuf36nq7w FOREIGN KEY (classroom_id) REFERENCES public.classrooms(classroom_id);

ALTER TABLE ONLY public.email_change_tokens
    ADD CONSTRAINT fk23m460o85ijr4b1scx06vp4nj FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.student_vocabulary
    ADD CONSTRAINT fk2d00tq968vx08f7exmmovvymu FOREIGN KEY (course_id) REFERENCES public.courses(course_id);

ALTER TABLE ONLY public.results
    ADD CONSTRAINT fk2tcf06lfue7s3om2fyh1tt032 FOREIGN KEY (challenge_id) REFERENCES public.challenges(challenge_id);

ALTER TABLE ONLY public.classroom_members
    ADD CONSTRAINT fk2ye3mv2v1nsg5q7cow8p5vf5j FOREIGN KEY (classroom_id) REFERENCES public.classrooms(classroom_id);

ALTER TABLE ONLY public.users
    ADD CONSTRAINT fk30eln17xo6cky5iq856pmad9b FOREIGN KEY (active_course_id) REFERENCES public.courses(course_id);

ALTER TABLE ONLY public.assignment_exercises
    ADD CONSTRAINT fk3pk5x6xyu73y7sunoih9y65bg FOREIGN KEY (assignment_id) REFERENCES public.classroom_assignments(assignment_id);

ALTER TABLE ONLY public.friendships
    ADD CONSTRAINT fk4mcscxflf13uk72aupf6uwbgn FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.verification_tokens
    ADD CONSTRAINT fk54y8mqsnq1rtyf581sfmrbp4f FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.dynamic_practice_attempts
    ADD CONSTRAINT fk623h84yyeojeenv51gty9j9kg FOREIGN KEY (course_id) REFERENCES public.courses(course_id);

ALTER TABLE ONLY public.challenges
    ADD CONSTRAINT fk6i0ihvuy14cu5014rik8bh2o3 FOREIGN KEY (lesson_id) REFERENCES public.lessons(lesson_id);

ALTER TABLE ONLY public.user_achievements
    ADD CONSTRAINT fk6vt5fpu0uta41vny1x6vpk45k FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.progress
    ADD CONSTRAINT fk7fyumbty8qgbd7sfbbjnqdo62 FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.assignment_accommodations
    ADD CONSTRAINT fk7y7ghc11san54lqvafcw3nc4c FOREIGN KEY (assignment_id) REFERENCES public.classroom_assignments(assignment_id);

ALTER TABLE ONLY public.lessons
    ADD CONSTRAINT fk838q271ou6dth6g4qckg0mlkf FOREIGN KEY (topic_id) REFERENCES public.lesson_topics(topic_id);

ALTER TABLE ONLY public.user_achievements
    ADD CONSTRAINT fk8ipvec6cs8t3g8515thtlsxuf FOREIGN KEY (achievement_id) REFERENCES public.achievements(achievement_id);

ALTER TABLE ONLY public.classrooms
    ADD CONSTRAINT fka9yroaq9q8bkmi9o7vjt66qkk FOREIGN KEY (teacher_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.classroom_members
    ADD CONSTRAINT fkae2pqhbi4lljq0mr42lvgraq8 FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.assignment_exercises
    ADD CONSTRAINT fkam94hnsrkyfcofl1pif3q3cxr FOREIGN KEY (exercise_id) REFERENCES public.exercises(exercise_id);

ALTER TABLE ONLY public.oauth_identities
    ADD CONSTRAINT fkcwhpmr8ej1s107ds2ex7afd65 FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.invitation_links
    ADD CONSTRAINT fke6g0bil41w8a364qcola1xfnd FOREIGN KEY (owner_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.assignment_accommodations
    ADD CONSTRAINT fkeq4hu5erkqxn1bdjf8kafodo2 FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.exercises
    ADD CONSTRAINT fkes9e0n86cjfb0l6349clxvxc1 FOREIGN KEY (lesson_id) REFERENCES public.lessons(lesson_id);

ALTER TABLE ONLY public.lesson_topics
    ADD CONSTRAINT fkev5e3dpqii5gs0l1ryelupw58 FOREIGN KEY (course_id) REFERENCES public.courses(course_id);

ALTER TABLE ONLY public.lesson_attempts
    ADD CONSTRAINT fkg1xk386uanlpaq3jukj5jwvnv FOREIGN KEY (user_user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.assignment_sessions
    ADD CONSTRAINT fkgff004yuia2rjmcjw80dlu9ja FOREIGN KEY (assignment_id) REFERENCES public.classroom_assignments(assignment_id);

ALTER TABLE ONLY public.assignment_sessions
    ADD CONSTRAINT fkh25gbdonviwfs4u5mm17kq5fc FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.password_reset_tokens
    ADD CONSTRAINT fkk3ndxg5xp6v7wd4gjyusp15gq FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.mail_outbox
    ADD CONSTRAINT fkk9dtkeimaddgwt6dinki6cp2b FOREIGN KEY (user_id) REFERENCES public.users(user_id) ON DELETE CASCADE;

ALTER TABLE ONLY public.progress
    ADD CONSTRAINT fkl0j4exxbrn12496b20t6o1kb3 FOREIGN KEY (lesson_id) REFERENCES public.lessons(lesson_id);

ALTER TABLE ONLY public.challenges
    ADD CONSTRAINT fkm0g80382v78i32u9q15fthgy9 FOREIGN KEY (opponent_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.student_vocabulary
    ADD CONSTRAINT fkm1yoyjij8ow9n98ago4288cg0 FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.dynamic_practice_attempts
    ADD CONSTRAINT fkmoh1fl3n2jjc1o1ahfrus9v22 FOREIGN KEY (user_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.admin_logs
    ADD CONSTRAINT fkoix4xxbvhimiroqel44k3h7uk FOREIGN KEY (admin_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.challenges
    ADD CONSTRAINT fkp3g5ahsfsus2779wu19379fxm FOREIGN KEY (winner_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.classrooms
    ADD CONSTRAINT fkptrcjflhvj48duhcag4f3x9j0 FOREIGN KEY (course_id) REFERENCES public.courses(course_id);

ALTER TABLE ONLY public.results
    ADD CONSTRAINT fkr1f5bj1n0u8whnrc9fjtseyx FOREIGN KEY (lesson_id) REFERENCES public.lessons(lesson_id);

ALTER TABLE ONLY public.classroom_assignments
    ADD CONSTRAINT fkrfk72gmvhwvlaioibjsvsdyqu FOREIGN KEY (classroom_id) REFERENCES public.classrooms(classroom_id);

ALTER TABLE ONLY public.challenges
    ADD CONSTRAINT fks36ddehsxepgh4og09er7ny1x FOREIGN KEY (challenger_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.friendships
    ADD CONSTRAINT fkt0mh1j446gu5rqba17rnknuil FOREIGN KEY (friend_id) REFERENCES public.users(user_id);

ALTER TABLE ONLY public.results
    ADD CONSTRAINT fkxtl9ahma532if6r68yvgo7ck FOREIGN KEY (user_id) REFERENCES public.users(user_id);
