ALTER TABLE public.assignment_sessions
    ADD COLUMN draft_teacher_score integer,
    ADD COLUMN draft_teacher_comment text;
