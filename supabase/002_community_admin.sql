-- Run after 001_accounts.sql. Messaging, moderation, consent choices, anonymous counts and admin tools.

create table public.profiles (
  id uuid primary key references auth.users(id) on delete cascade,
  handle text not null unique check (handle ~ '^[a-z0-9_]{3,20}$'),
  banned boolean not null default false
);
create table public.admins (user_id uuid primary key references auth.users(id) on delete cascade);
create table public.blocks (
  blocker uuid not null references auth.users(id) on delete cascade,
  blocked uuid not null references auth.users(id) on delete cascade,
  primary key (blocker, blocked),
  check (blocker <> blocked)
);
create table public.messages (
  id bigint generated always as identity primary key,
  sender uuid not null references auth.users(id) on delete cascade,
  recipient uuid not null references auth.users(id) on delete cascade,
  body text not null check (char_length(btrim(body)) between 1 and 1000),
  created_at timestamptz not null default now(),
  removed boolean not null default false
);
create index on public.messages (recipient, id);
create index on public.messages (sender, created_at);
create table public.reports (
  id bigint generated always as identity primary key,
  reporter uuid references auth.users(id) on delete set null,
  reported uuid references auth.users(id) on delete set null,
  message_id bigint,
  message_copy text,          -- only the reported message, so moderators never browse conversations
  reason text not null check (char_length(reason) between 3 and 500),
  status text not null default 'open' check (status in ('open','resolved','dismissed')),
  created_at timestamptz not null default now()
);
create table public.consent_choices (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  purpose text not null check (purpose in ('analytics','notifications')),
  granted boolean not null,
  policy_version text not null check (char_length(policy_version) <= 20),
  created_at timestamptz not null default now()
);
create table public.usage_counts (
  day date not null default current_date,
  name text not null,
  app_version text not null,
  count bigint not null default 1,
  primary key (day, name, app_version)
);
create table public.app_config (key text primary key, enabled boolean not null);
insert into public.app_config values ('buses', true), ('flights', true), ('messaging', true);
create table public.admin_log (
  id bigint generated always as identity primary key,
  admin uuid, action text not null, target text, at timestamptz not null default now()
);
create table public.deletion_log (
  id bigint generated always as identity primary key,
  account_ref text not null, completed_at timestamptz not null default now()
);

-- No direct table access except what is granted below; everything else goes through functions.
do $$ declare t text; begin
  foreach t in array array['profiles','admins','blocks','messages','reports','consent_choices','usage_counts','app_config','admin_log','deletion_log'] loop
    execute format('alter table public.%I enable row level security', t);
    execute format('revoke all on public.%I from anon, authenticated', t);
  end loop;
end $$;

create function public.is_admin() returns boolean language sql stable security definer set search_path = '' as
$$ select exists (select 1 from public.admins where user_id = auth.uid()) $$;

grant select on public.profiles, public.blocks, public.messages, public.consent_choices to authenticated;
create policy own_profile on public.profiles for select to authenticated using (id = auth.uid());
create policy own_blocks on public.blocks for select to authenticated using (blocker = auth.uid());
create policy own_messages on public.messages for select to authenticated
  using (not removed and (sender = auth.uid() or (recipient = auth.uid()
         and not exists (select 1 from public.blocks b where b.blocker = auth.uid() and b.blocked = sender))));
create policy own_choices on public.consent_choices for select to authenticated using (user_id = auth.uid());
grant select on public.app_config to anon, authenticated;
create policy read_config on public.app_config for select to anon, authenticated using (true);

create function public.set_handle(new_handle text) returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'Not signed in'; end if;
  insert into public.profiles (id, handle) values (auth.uid(), lower(btrim(new_handle)))
    on conflict (id) do update set handle = excluded.handle;
exception
  when unique_violation then raise exception 'That name is taken';
  when check_violation then raise exception 'Use 3 to 20 letters, numbers or _';
end $$;

create function public.send_message(to_handle text, body text) returns void language plpgsql security definer set search_path = '' as $$
declare me uuid := auth.uid(); them uuid;
begin
  if me is null then raise exception 'Not signed in'; end if;
  if not (select enabled from public.app_config where key = 'messaging') then raise exception 'Messaging is switched off'; end if;
  if not exists (select 1 from public.profiles where id = me and not banned) then raise exception 'Choose a name first, or your account is restricted'; end if;
  -- One lock per sender, so parallel requests cannot slip past the limits.
  perform pg_advisory_xact_lock(hashtext(me::text));
  if (select count(*) from public.messages m where m.sender = me and m.created_at > now() - interval '1 minute') >= 10
     or (select count(*) from public.messages m where m.sender = me and m.created_at > now() - interval '1 day') >= 200 then
    raise exception 'You are sending too fast. Try again later.';
  end if;
  select id into them from public.profiles where handle = lower(btrim(to_handle)) and not banned;
  -- The same answer for unknown and blocking users, so blocks are not revealed.
  if them is null or them = me or exists (select 1 from public.blocks where (blocker = them and blocked = me) or (blocker = me and blocked = them)) then
    raise exception 'Message could not be delivered';
  end if;
  insert into public.messages (sender, recipient, body) values (me, them, send_message.body);
  -- Retention: a sender's messages older than 180 days are removed when they next send.
  delete from public.messages m where m.sender = me and m.created_at < now() - interval '180 days';
end $$;

-- A name is revealed only for someone you already share a message or block with.
create function public.handle_of(who uuid) returns text language sql stable security definer set search_path = '' as $$
  select p.handle from public.profiles p where p.id = who and (
    who = auth.uid()
    or exists (select 1 from public.messages m where (m.sender = who and m.recipient = auth.uid()) or (m.recipient = who and m.sender = auth.uid()))
    or exists (select 1 from public.blocks b where b.blocker = auth.uid() and b.blocked = who))
$$;

create function public.my_messages() returns table (id bigint, other text, mine boolean, body text, created_at timestamptz)
language sql stable security invoker set search_path = '' as $$
  select m.id, public.handle_of(case when m.sender = auth.uid() then m.recipient else m.sender end),
         m.sender = auth.uid(), m.body, m.created_at
  from public.messages m order by m.id desc limit 200
$$;
create function public.set_block(who_handle text, on_off boolean) returns void language plpgsql security definer set search_path = '' as $$
declare them uuid;
begin
  if auth.uid() is null then raise exception 'Not signed in'; end if;
  select id into them from public.profiles where handle = lower(btrim(who_handle));
  if them is null or them = auth.uid() then raise exception 'No such user'; end if;
  if on_off then insert into public.blocks values (auth.uid(), them) on conflict do nothing;
  else delete from public.blocks where blocker = auth.uid() and blocked = them; end if;
end $$;
create function public.my_blocks() returns table (handle text) language sql stable security invoker set search_path = '' as
$$ select public.handle_of(b.blocked) from public.blocks b $$;

-- Report a message you received, or a user by name.
create function public.file_report(who_handle text, message bigint, reason text) returns void language plpgsql security definer set search_path = '' as $$
declare them uuid; copy text;
begin
  if auth.uid() is null then raise exception 'Not signed in'; end if;
  if (select count(*) from public.reports r where r.reporter = auth.uid() and r.created_at > now() - interval '1 day') >= 20 then
    raise exception 'Report limit reached for today';
  end if;
  if message is not null then
    select m.sender, m.body into them, copy from public.messages m where m.id = message and m.recipient = auth.uid();
    if them is null then raise exception 'You can only report messages sent to you'; end if;
  else
    select id into them from public.profiles where handle = lower(btrim(who_handle));
    if them is null or them = auth.uid() then raise exception 'No such user'; end if;
  end if;
  insert into public.reports (reporter, reported, message_id, message_copy, reason) values (auth.uid(), them, message, copy, btrim(reason));
end $$;

create function public.set_choice(purpose text, granted boolean, policy_version text) returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'Not signed in'; end if;
  if (select count(*) from public.consent_choices c where c.user_id = auth.uid() and c.created_at > now() - interval '1 day') >= 50 then
    raise exception 'Too many changes today';
  end if;
  insert into public.consent_choices (user_id, purpose, granted, policy_version) values (auth.uid(), purpose, granted, policy_version);
end $$;

-- Anonymous totals: no user, device or time of day. Unknown names are ignored.
create function public.count_event(event text, app_version text) returns void language plpgsql security definer set search_path = '' as $$
begin
  if event not in ('app_open','map','routes','stops','plan','flights_on','crash','bus_error','flight_error')
     or app_version !~ '^[0-9]{1,2}\.[0-9]{1,2}\.[0-9]{1,2}$' then return; end if;
  -- Cap new rows per day so made-up version numbers cannot fill the table.
  if (select count(*) from public.usage_counts c where c.day = current_date) >= 200
     and not exists (select 1 from public.usage_counts c where c.day = current_date and c.name = event and c.app_version = count_event.app_version) then return; end if;
  insert into public.usage_counts as u (name, app_version) values (event, app_version)
    on conflict on constraint usage_counts_pkey do update set count = u.count + 1;
end $$;

-- Administrator functions: each checks the role and writes the action to admin_log.
create function public.admin_audit(action text, target text) returns void language plpgsql security definer set search_path = '' as $$
begin
  if not public.is_admin() then raise exception 'Administrators only'; end if;
  insert into public.admin_log (admin, action, target) values (auth.uid(), action, target);
end $$;
create function public.admin_users() returns table (id uuid, email text, handle text, banned boolean, created_at timestamptz)
language plpgsql security definer set search_path = '' as $$
begin
  perform public.admin_audit('view_users', null);
  return query select u.id, left(u.email::text, 2) || '***@' || split_part(u.email::text, '@', 2), p.handle, coalesce(p.banned, false), u.created_at
    from auth.users u left join public.profiles p on p.id = u.id order by u.created_at desc limit 500;
end $$;
create function public.admin_set_banned(who uuid, value boolean) returns void language plpgsql security definer set search_path = '' as $$
begin
  perform public.admin_audit(case when value then 'ban' else 'unban' end, who::text);
  update public.profiles set banned = value where id = who;
end $$;
create function public.admin_reports() returns setof public.reports language plpgsql security definer set search_path = '' as $$
begin
  perform public.admin_audit('view_reports', null);
  delete from public.reports where created_at < now() - interval '90 days';
  return query select * from public.reports order by (status <> 'open'), id desc limit 200;
end $$;
create function public.admin_resolve(report bigint, new_status text, remove_message boolean) returns void language plpgsql security definer set search_path = '' as $$
begin
  perform public.admin_audit('report_' || new_status || case when remove_message then '_removed' else '' end, report::text);
  update public.reports set status = new_status where id = report;
  if remove_message then
    update public.messages set removed = true where id = (select message_id from public.reports where id = report);
  end if;
end $$;
create function public.admin_set_config(config_key text, value boolean) returns void language plpgsql security definer set search_path = '' as $$
begin
  perform public.admin_audit('config_' || config_key || '_' || value::text, null);
  update public.app_config set enabled = value where key = config_key;
end $$;
create function public.admin_overview() returns json language plpgsql security definer set search_path = '' as $$
begin
  perform public.admin_audit('view_overview', null);
  return json_build_object(
    'usage', (select coalesce(json_agg(x), '[]') from (select * from public.usage_counts where day > current_date - 30 order by day desc, name) x),
    'log', (select coalesce(json_agg(x), '[]') from (select action, target, at from public.admin_log order by id desc limit 100) x),
    'deletions', (select coalesce(json_agg(x), '[]') from (select account_ref, completed_at from public.deletion_log order by id desc limit 100) x),
    'consents', (select coalesce(json_agg(x), '[]') from (
        select user_id, 'terms_and_privacy' as purpose, true as granted, policy_version, accepted_at as at from public.consents
        union all select user_id, purpose, granted, policy_version, created_at from public.consent_choices
        order by at desc limit 200) x),
    'config', (select coalesce(json_agg(x), '[]') from (select * from public.app_config order by key) x));
end $$;

-- Deletion now records that it happened, without keeping who it was.
create or replace function public.delete_my_account() returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'Not signed in'; end if;
  insert into public.deletion_log (account_ref) values (substr(md5(auth.uid()::text), 1, 12));
  delete from auth.users where id = auth.uid();
end $$;

-- Functions are callable by nobody by default, then granted one by one.
do $$ declare f regprocedure; begin
  for f in select p.oid::regprocedure from pg_proc p join pg_namespace n on n.oid = p.pronamespace where n.nspname = 'public' loop
    execute format('revoke all on function %s from public, anon, authenticated', f);
  end loop;
end $$;
grant execute on function public.delete_my_account(), public.is_admin(), public.set_handle(text), public.send_message(text,text),
  public.my_messages(), public.handle_of(uuid), public.set_block(text,boolean), public.my_blocks(), public.file_report(text,bigint,text),
  public.set_choice(text,boolean,text), public.admin_users(), public.admin_set_banned(uuid,boolean), public.admin_reports(),
  public.admin_resolve(bigint,text,boolean), public.admin_set_config(text,boolean), public.admin_overview() to authenticated;
grant execute on function public.count_event(text,text) to anon, authenticated;
