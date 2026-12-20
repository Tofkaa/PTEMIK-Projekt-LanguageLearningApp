CREATE TABLE public.daily_streak_credits (
    user_id uuid NOT NULL REFERENCES public.users(user_id) ON DELETE CASCADE,
    activity_day date NOT NULL,
    PRIMARY KEY (user_id, activity_day)
);

-- The previous counter describes a contiguous run ending on the last activity date.
INSERT INTO public.daily_streak_credits (user_id, activity_day)
SELECT u.user_id, u.last_activity_date - days.offset_from_last
FROM public.users u
CROSS JOIN LATERAL generate_series(0, greatest(u.streak, 1) - 1) AS days(offset_from_last)
WHERE u.last_activity_date IS NOT NULL AND u.role <> 'DELETED';

ALTER TABLE public.assignment_sessions ADD COLUMN streak_awarded_day date;
