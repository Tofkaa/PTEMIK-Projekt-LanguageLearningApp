create unique index if not exists uk_r36_progress_level
    on progress (user_id, lesson_id, completed_difficulty) nulls not distinct;
create unique index if not exists uk_r36_user_achievement
    on user_achievements (user_id, achievement_id);
create unique index if not exists uk_r36_vocab_key
    on student_vocabulary (user_id, course_id, normalize(lower(btrim(word)), NFC));
create unique index if not exists uk_r36_friend_pair
    on friendships (least(user_id, friend_id), greatest(user_id, friend_id));
do $body$
begin
    if not exists (select 1 from pg_constraint
                   where conrelid='friendships'::regclass and conname='ck_r36_friend_not_self') then
        alter table friendships add constraint ck_r36_friend_not_self check (user_id <> friend_id);
    end if;
end
$body$;
