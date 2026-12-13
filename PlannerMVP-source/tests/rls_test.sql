\set ON_ERROR_STOP on
insert into auth.users values ('00000000-0000-0000-0000-00000000000a'), ('00000000-0000-0000-0000-00000000000b');
create function pg_temp.expect(ok boolean, name text) returns text language plpgsql as
$$ begin if ok then return 'PASS ' || name; end if; raise exception 'FAIL %', name; end $$;
grant execute on function pg_temp.expect(boolean, text) to anon, authenticated;

set role anon;
select pg_temp.expect((select count(*) from templates) = 5, 'anonymous can list published templates');
reset role;
update templates set is_published = false where slug = 'blank-notes';
update templates set content = jsonb_set(content, '{background}', '"#000000"') where slug = 'daily-focus';
set role anon;
select pg_temp.expect((select count(*) from templates) = 4, 'unpublished templates are hidden');
select pg_temp.expect((select version from templates where slug = 'daily-focus') = 2, 'content change bumps version');
reset role;

set role authenticated;
set test.uid = '00000000-0000-0000-0000-00000000000a';
insert into planners (id, title, plan_date, content, updated_at_ms) values
  ('11111111-1111-1111-1111-111111111111', 'mine', '2026-12-12', '{"v":1}', 100);
update planners set content = '{"v":2}', updated_at_ms = 200 where id = '11111111-1111-1111-1111-111111111111';
update planners set content = '{"v":0}', updated_at_ms = 50 where id = '11111111-1111-1111-1111-111111111111';
select pg_temp.expect((select content->>'v' from planners) = '2', 'stale write is ignored');
select pg_temp.expect((select count(*) from planner_history) = 1, 'previous content is kept in history');
insert into planners (id, title, plan_date, content, updated_at_ms) values
  ('11111111-1111-1111-1111-111111111111', 'mine', '2026-12-12', '{"v":3}', 300)
  on conflict (id) do update set content = excluded.content, updated_at_ms = excluded.updated_at_ms;
select pg_temp.expect((select content->>'v' from planners) = '3', 'repeat upsert updates in place');

set test.uid = '00000000-0000-0000-0000-00000000000b';
select pg_temp.expect((select count(*) from planners) = 0, 'another user sees no planners');
select pg_temp.expect((select count(*) from planner_history) = 0, 'another user sees no history');
do $$ begin
  insert into reminders (id, planner_id, title, remind_at) values
    (gen_random_uuid(), '11111111-1111-1111-1111-111111111111', 'x', now());
  raise exception 'FAIL reminder on another user''s planner was accepted';
exception when insufficient_privilege then raise notice 'PASS cannot attach a reminder to another user''s planner';
end $$;
