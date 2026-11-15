create table reward_economy (
    singleton boolean primary key default true check (singleton),
    activated_at timestamptz not null default current_timestamp,
    daily_points integer not null default 10 check (daily_points > 0),
    lesson_points integer not null default 5 check (lesson_points > 0),
    mastery_points integer not null default 10 check (mastery_points > 0),
    course_points integer not null default 40 check (course_points > 0),
    lessons_milestone_points integer not null default 20 check (lessons_milestone_points > 0),
    week_points integer not null default 20 check (week_points > 0),
    month_points integer not null default 60 check (month_points > 0),
    vocabulary_points integer not null default 25 check (vocabulary_points > 0)
);
insert into reward_economy default values;

create table reward_catalog (
    item_id uuid primary key,
    kind varchar(16) not null check (kind in ('FRAME', 'BACKGROUND', 'BIOGRAPHY')),
    name varchar(80) not null,
    description varchar(300) not null,
    price integer not null check (price between 0 and 1000000),
    color varchar(7),
    accent varchar(7),
    pattern varchar(16),
    active boolean not null default true,
    revision bigint not null default 0,
    check (case kind
        when 'BIOGRAPHY' then color is null and accent is null and pattern is null
        else color is not null and color ~ '^#[0-9a-fA-F]{6}$'
             and accent is not null and accent ~ '^#[0-9a-fA-F]{6}$'
             and pattern is not null
             and ((kind = 'FRAME' and pattern in ('SOLID', 'BOTANICAL', 'STARS'))
               or (kind = 'BACKGROUND' and pattern in ('SOLID', 'PAPER', 'WAVES', 'STARS')))
    end)
);
create unique index reward_catalog_single_biography on reward_catalog (kind) where kind = 'BIOGRAPHY';

create table reward_accounts (
    user_id uuid primary key references users on delete cascade,
    balance bigint not null default 0 check (balance >= 0),
    biography varchar(160) not null default '',
    biography_visibility varchar(16) not null default 'HIDDEN'
        check (biography_visibility in ('HIDDEN', 'FRIENDS', 'PROFILE'))
);

create table reward_ledger (
    user_id uuid not null references reward_accounts on delete cascade,
    kind varchar(24) not null,
    source text not null,
    amount integer not null,
    occurred_at timestamptz not null default current_timestamp,
    primary key (user_id, kind, source),
    check ((kind = 'PURCHASE' and amount <= 0) or (kind <> 'PURCHASE' and amount > 0))
);

create table reward_owned_items (
    user_id uuid not null references reward_accounts on delete cascade,
    item_id uuid not null references reward_catalog,
    acquired_at timestamptz not null default current_timestamp,
    primary key (user_id, item_id)
);

create table reward_equipment (
    user_id uuid not null,
    kind varchar(16) not null check (kind in ('FRAME', 'BACKGROUND')),
    item_id uuid not null,
    primary key (user_id, kind),
    foreign key (user_id, item_id) references reward_owned_items on delete cascade
);

create table reward_learning_days (
    user_id uuid not null references reward_accounts on delete cascade,
    learning_day date not null,
    primary key (user_id, learning_day)
);

create table reward_review_days (
    user_id uuid not null references reward_accounts on delete cascade,
    learning_day date not null,
    language_code text not null,
    word_key text not null,
    primary key (user_id, learning_day, language_code, word_key)
);

create table reward_review_schedule (
    user_id uuid not null references reward_accounts on delete cascade,
    language_code text not null,
    word_key text not null,
    next_eligible_at timestamptz not null,
    primary key (user_id, language_code, word_key)
);

create table reward_mastered_words (
    user_id uuid not null references users on delete cascade,
    language_code text not null,
    word_key text not null,
    primary key (user_id, language_code, word_key)
);

-- The stable (target language, normalized word) identity spans duplicate courses and recreated cards.
create view reward_curricular_terms as
select distinct c.course_id, lower(c.language_code) as language_code,
       lower(coalesce(c.dictionary_language_code, c.language_code)) as dictionary_language_code,
       normalize(lower(btrim(term.word)), NFC) as word_key, term.meaning
from courses c
join lesson_topics t on t.course_id = c.course_id and t.is_active
join lessons l on l.topic_id = t.topic_id and l.is_active
join exercises e on e.lesson_id = l.lesson_id and e.is_active
cross join lateral (
    select pair->>'word' as word, pair->>'meaning' as meaning
    from jsonb_array_elements(case when jsonb_typeof(e.correct_answer->'pairs') = 'array'
        then e.correct_answer->'pairs' else '[]'::jsonb end) as pair
    where e.type = 'WORD_MATCHING'
    union all
    select target_term, native_term
    from jsonb_array_elements(case when jsonb_typeof(e.content->'hintParts') = 'array'
        then e.content->'hintParts' else '[]'::jsonb end) with ordinality as separator(part, position)
    cross join lateral (select (e.content->'hintParts')->((separator.position - 2)::integer) as left_part,
                               (e.content->'hintParts')->(separator.position::integer) as right_part) sides
    cross join lateral regexp_split_to_table(
        case when sides.left_part->>'lang' = c.language_code then sides.left_part->>'text'
             else sides.right_part->>'text' end, '\s*/\s*') as target_term
    cross join lateral regexp_split_to_table(
        case when sides.left_part->>'lang' = 'hu' then sides.left_part->>'text'
             else sides.right_part->>'text' end, '\s*/\s*') as native_term
    where btrim(separator.part->>'text') = '=' and separator.position > 1
      and ((sides.left_part->>'lang' = 'hu' and sides.right_part->>'lang' = c.language_code)
        or (sides.right_part->>'lang' = 'hu' and sides.left_part->>'lang' = c.language_code))
    union all
    select token, null::text
    from regexp_split_to_table(concat_ws(' ',
        case when lower(e.content->>'questionLang') = lower(c.language_code) then e.content->>'question' end,
        case when lower(e.content->>'answerLang') = lower(c.language_code) then e.correct_answer->>'answer' end),
        '[^[:alpha:]’''-]+') as token
) term
where c.status = 'PUBLISHED' and nullif(btrim(term.word), '') is not null;

create view reward_eligible_cards as
select distinct v.vocabulary_id, v.user_id, term.language_code, term.word_key, v.srs_level, v.next_practice_at, v.last_practiced_at
from student_vocabulary v
join reward_curricular_terms term
  on term.course_id = v.course_id and term.word_key = normalize(lower(btrim(v.word)), NFC)
left join dictionary_translations d on d.translation_id = v.shared_translation_id
where not v.personal_meaning and not coalesce(d.invalidated, false)
  and (normalize(lower(btrim(term.meaning)), NFC) = normalize(lower(btrim(v.translation)), NFC)
    or (d.origin = 'ADMIN' and d.word_key = term.word_key and d.source_language = term.dictionary_language_code
        and d.target_language = 'hu' and d.translation_version = v.shared_translation_version
        and d.translation = v.translation));

insert into reward_accounts (user_id)
select distinct ec.user_id from reward_eligible_cards ec join users u on u.user_id = ec.user_id
where ec.last_practiced_at is not null and u.role <> 'DELETED';

insert into reward_review_schedule (user_id, language_code, word_key, next_eligible_at)
select ec.user_id, ec.language_code, ec.word_key, max(ec.next_practice_at)
from reward_eligible_cards ec join reward_accounts r on r.user_id = ec.user_id
where ec.last_practiced_at is not null
group by ec.user_id, ec.language_code, ec.word_key;

insert into reward_mastered_words (user_id, language_code, word_key)
select distinct ec.user_id, ec.language_code, ec.word_key
from reward_eligible_cards ec join users u on u.user_id = ec.user_id
where ec.srs_level >= 6 and u.role <> 'DELETED';

-- Baseline independent results from before V15 are milestone inputs, never ledger credits.
create table reward_independent_lessons (
    user_id uuid not null references users on delete cascade,
    lesson_id uuid not null references lessons on delete cascade,
    primary key (user_id, lesson_id)
);
insert into reward_independent_lessons (user_id, lesson_id)
select distinct r.user_id, r.lesson_id from results r
join users u on u.user_id = r.user_id and u.role <> 'DELETED'
where r.is_challenge_result = false and r.is_test_result = false and r.challenge_id is null and r.score >= 60;

-- Capture mastery already reached at launch, including mastery obtained through challenges.
create table reward_previous_mastery (
    user_id uuid not null references users on delete cascade,
    lesson_id uuid not null references lessons on delete cascade,
    primary key (user_id, lesson_id)
);
with levels as (
    select lesson_id, count(distinct upper(difficulty)) as total
    from exercises where is_active and upper(difficulty) in ('EASY', 'MEDIUM', 'HARD')
    group by lesson_id having count(distinct upper(difficulty)) >= 2
)
insert into reward_previous_mastery (user_id, lesson_id)
select p.user_id, p.lesson_id
from progress p join levels on levels.lesson_id = p.lesson_id
join users u on u.user_id = p.user_id and u.role <> 'DELETED'
where p.is_completed and exists (
    select 1 from exercises e where e.lesson_id = p.lesson_id and e.is_active
      and upper(e.difficulty) in ('EASY', 'MEDIUM', 'HARD')
      and upper(e.difficulty) = upper(p.completed_difficulty))
group by p.user_id, p.lesson_id, levels.total
having count(distinct upper(p.completed_difficulty)) = levels.total;

insert into reward_catalog (item_id, kind, name, description, price, color, accent, pattern) values
('16000000-0000-4000-8000-000000000001', 'FRAME', 'Kék kör', 'Vékony, kék avatarkeret.', 30, '#1876c6', '#58b7ed', 'SOLID'),
('16000000-0000-4000-8000-000000000002', 'FRAME', 'Levélkoszorú', 'Zöld keret levélmintával.', 90, '#30745a', '#9dcb71', 'BOTANICAL'),
('16000000-0000-4000-8000-000000000003', 'FRAME', 'Csillagkép', 'Sötétkék keret világos csillagokkal.', 180, '#443598', '#e8d6ff', 'STARS'),
('16000000-0000-4000-8000-000000000004', 'BACKGROUND', 'Mélykék', 'Egyszínű mélykék profilháttér.', 35, '#142d53', '#4d84bb', 'SOLID'),
('16000000-0000-4000-8000-000000000005', 'BACKGROUND', 'Zsályazöld', 'Egyszínű zsályazöld profilháttér.', 50, '#9eaf96', '#dde9d1', 'SOLID'),
('16000000-0000-4000-8000-000000000006', 'BACKGROUND', 'Papírtextúra', 'Finoman szemcsés világos háttér.', 75, '#eddcc2', '#a58261', 'PAPER'),
('16000000-0000-4000-8000-000000000007', 'BACKGROUND', 'Lágy hullámok', 'Kékeszöld háttér hullámmintával.', 120, '#215a68', '#75c4be', 'WAVES'),
('16000000-0000-4000-8000-000000000008', 'BACKGROUND', 'Csillagos ég', 'Éjszakai égbolt apró csillagokkal.', 220, '#17183b', '#e0cbff', 'STARS'),
('16000000-0000-4000-8000-000000000009', 'BIOGRAPHY', 'Bemutatkozás', 'Rövid szövegmező a profilodon.', 60, null, null, null);
