-- Run once in Supabase: SQL Editor > New query. Then run seed.sql.
-- Also enable Authentication > Sign In / Providers > Allow anonymous sign-ins.

create table public.templates (
  id             uuid primary key default gen_random_uuid(),
  slug           text not null unique,
  name           text not null,
  category       text not null default 'General',
  description    text not null default '',
  color          text not null default '#EEEEEE',
  icon           text not null default '📄',
  content        jsonb not null check (
                   jsonb_typeof(content->'elements') = 'array'
                   and content ? 'schemaVersion'
                   and pg_column_size(content) < 262144),
  version        int not null default 1,
  sort_order     int not null default 0,
  is_published   boolean not null default false,
  created_at     timestamptz not null default now(),
  updated_at     timestamptz not null default now()
);
create index templates_listing on public.templates (sort_order) where is_published;

create table public.planners (
  id             uuid primary key,                       -- generated on the phone
  user_id        uuid not null default auth.uid() references auth.users on delete cascade,
  template_id    uuid references public.templates on delete set null,
  title          text not null check (char_length(title) <= 200),
  plan_date      date not null,
  content        jsonb not null check (pg_column_size(content) < 1048576),
  updated_at_ms  bigint not null,                        -- phone clock, rejects stale writes
  deleted_at     timestamptz,
  created_at     timestamptz not null default now()
);
create index planners_by_user on public.planners (user_id, plan_date) where deleted_at is null;

create table public.reminders (
  id             uuid primary key,
  user_id        uuid not null default auth.uid() references auth.users on delete cascade,
  planner_id     uuid not null references public.planners on delete cascade,
  title          text not null,
  remind_at      timestamptz not null,
  enabled        boolean not null default true
);
create index reminders_by_user on public.reminders (user_id, remind_at);

create table public.planner_history (
  id             bigint generated always as identity primary key,
  planner_id     uuid not null references public.planners on delete cascade,
  user_id        uuid not null references auth.users on delete cascade,
  content        jsonb not null,
  created_at     timestamptz not null default now()
);
create index history_by_planner on public.planner_history (planner_id, created_at desc);

-- Bump a template's version whenever its layout changes, so phones show "Update available".
create function public.bump_template_version() returns trigger language plpgsql as $$
begin
  if new.content is distinct from old.content then new.version := old.version + 1; end if;
  new.updated_at := now();
  return new;
end $$;
create trigger template_version before update on public.templates
  for each row execute function public.bump_template_version();

-- Ignore out-of-order writes, and keep the previous content (at most one per 5 minutes, 20 per planner).
create function public.guard_planner() returns trigger language plpgsql security definer set search_path = public as $$
begin
  if new.updated_at_ms < old.updated_at_ms then return null; end if;
  if new.content is distinct from old.content and not exists (
       select 1 from planner_history where planner_id = old.id and created_at > now() - interval '5 minutes') then
    insert into planner_history (planner_id, user_id, content) values (old.id, old.user_id, old.content);
    delete from planner_history where planner_id = old.id and id not in (
      select id from planner_history where planner_id = old.id order by id desc limit 20);
  end if;
  return new;
end $$;
create trigger planner_guard before update on public.planners
  for each row execute function public.guard_planner();

alter table public.templates       enable row level security;
alter table public.planners        enable row level security;
alter table public.reminders       enable row level security;
alter table public.planner_history enable row level security;

create policy "read published templates" on public.templates for select using (is_published);
create policy "own planners" on public.planners for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy "own reminders" on public.reminders for all to authenticated
  using (user_id = auth.uid())
  with check (user_id = auth.uid() and exists (
    select 1 from public.planners p where p.id = planner_id and p.user_id = auth.uid()));
create policy "own history" on public.planner_history for select to authenticated using (user_id = auth.uid());

grant usage on schema public to anon, authenticated;
grant select on public.templates to anon, authenticated;
grant select, insert, update on public.planners, public.reminders to authenticated;
grant select on public.planner_history to authenticated;
