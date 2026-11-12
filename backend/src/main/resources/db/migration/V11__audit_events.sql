CREATE TABLE public.audit_events (
    event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    event_number bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    occurred_at timestamp with time zone NOT NULL DEFAULT clock_timestamp(),
    actor_id uuid,
    actor_system character varying(80),
    action character varying(100) NOT NULL,
    object_type character varying(80) NOT NULL,
    object_id uuid,
    subject_id uuid,
    outcome character varying(16) NOT NULL,
    before_state jsonb,
    after_state jsonb,
    reason character varying(1000),
    CONSTRAINT audit_events_actor_check CHECK (actor_id IS NULL OR actor_system IS NULL),
    CONSTRAINT audit_events_outcome_check CHECK (outcome IN ('SUCCEEDED', 'FAILED'))
);

CREATE INDEX idx_audit_events_time ON public.audit_events (occurred_at, event_id);
CREATE INDEX idx_audit_events_actor ON public.audit_events (actor_id, occurred_at, event_id);
CREATE INDEX idx_audit_events_system ON public.audit_events (actor_system, occurred_at, event_id);
CREATE INDEX idx_audit_events_action ON public.audit_events (action, occurred_at, event_id);
CREATE INDEX idx_audit_events_object ON public.audit_events (object_type, object_id, occurred_at, event_id);
CREATE INDEX idx_audit_events_subject ON public.audit_events (subject_id, occurred_at, event_id);
