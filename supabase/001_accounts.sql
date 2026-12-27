-- Run once in the Supabase SQL editor.
create table public.consents (
  id bigint generated always as identity primary key,
  user_id uuid not null references auth.users(id) on delete cascade,
  policy_version text not null check (char_length(policy_version) <= 20),
  accepted_at timestamptz not null default now()
);
alter table public.consents enable row level security;
revoke all on public.consents from anon, authenticated;
grant select on public.consents to authenticated;
create policy "read own consent" on public.consents for select to authenticated using (auth.uid() = user_id);

-- The server records consent and its time; the app cannot edit these rows.
create function public.record_consent() returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if new.raw_user_meta_data->>'policy_version' is null then
    raise exception 'Terms must be accepted';
  end if;
  insert into public.consents (user_id, policy_version) values (new.id, new.raw_user_meta_data->>'policy_version');
  return new;
end $$;
create trigger record_consent after insert on auth.users for each row execute function public.record_consent();

-- Lets a signed-in user delete only their own account.
create function public.delete_my_account() returns void language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null then raise exception 'Not signed in'; end if;
  delete from auth.users where id = auth.uid();
end $$;
revoke all on function public.delete_my_account() from public, anon;
grant execute on function public.delete_my_account() to authenticated;
revoke all on function public.record_consent() from public, anon, authenticated;
