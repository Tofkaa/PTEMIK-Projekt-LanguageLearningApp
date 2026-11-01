-- Transactional, restart-safe installation. Parent edits refresh only affected attempts.
alter table assignment_sessions add column if not exists expiry_due_at timestamptz;
alter table assignment_sessions add column if not exists expiry_retry_at timestamptz not null default '-infinity';
alter table assignment_sessions add column if not exists expiry_token uuid;
alter table challenges add column if not exists expiry_retry_at timestamptz not null default '-infinity';
alter table challenges add column if not exists expiry_token uuid;

create or replace function expiry_session_due_v1() returns trigger language plpgsql as $body$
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
end $body$;
create trigger expiry_session_v1 before insert or update of assignment_id,started_at,finished_at,
    allocated_exercise_ids,timing_initialized,effective_time_limit_minutes,effective_available_until
    on assignment_sessions for each row execute function expiry_session_due_v1();

create or replace function expiry_assignment_refresh_v1() returns trigger language plpgsql as $body$
begin
    update assignment_sessions set started_at=started_at where assignment_id=new.assignment_id and finished_at is null;
    return new;
end $body$;
drop trigger if exists expiry_assignment_v1 on classroom_assignments;
create trigger expiry_assignment_v1 after update of time_limit_minutes,available_until,allow_latesubmission,is_active,classroom_id
    on classroom_assignments for each row
    when (row(old.time_limit_minutes,old.available_until,old.allow_latesubmission,old.is_active,old.classroom_id)
          is distinct from row(new.time_limit_minutes,new.available_until,new.allow_latesubmission,new.is_active,new.classroom_id))
    execute function expiry_assignment_refresh_v1();

create or replace function expiry_classroom_refresh_v1() returns trigger language plpgsql as $body$
begin
    update assignment_sessions s set started_at=s.started_at from classroom_assignments a
        where s.assignment_id=a.assignment_id and a.classroom_id=new.classroom_id and s.finished_at is null;
    return new;
end $body$;
drop trigger if exists expiry_classroom_v1 on classrooms;
create trigger expiry_classroom_v1 after update of is_active on classrooms
    for each row when (old.is_active is distinct from new.is_active) execute function expiry_classroom_refresh_v1();

update assignment_sessions set started_at=started_at;
create index if not exists idx_sessions_expiry_ready on assignment_sessions
    (greatest(expiry_due_at,expiry_retry_at),session_id) where expiry_due_at is not null;
create index if not exists idx_sessions_expiry_due on assignment_sessions
    (expiry_due_at,session_id) where expiry_due_at is not null;
create index if not exists idx_challenges_expiry_ready on challenges
    (greatest(end_time,expiry_retry_at),challenge_id) where status in ('DRAFT','PENDING') and end_time is not null;
create index if not exists idx_challenges_expiry_due on challenges
    (end_time,challenge_id) where status in ('DRAFT','PENDING') and end_time is not null;
