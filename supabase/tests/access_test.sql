\set ON_ERROR_STOP on
create table results (name text, ok boolean);
grant all on results to anon, authenticated;
-- expect_error: the statement must fail.
create function expect_error(q text) returns boolean language plpgsql as $$
begin execute q; return false; exception when others then return true; end $$;
insert into auth.users (id, email, raw_user_meta_data) values
 ('00000000-0000-0000-0000-00000000000a','alice@example.com','{"policy_version":"t"}'),
 ('00000000-0000-0000-0000-00000000000b','bob@example.com','{"policy_version":"t"}'),
 ('00000000-0000-0000-0000-00000000000c','carol@example.com','{"policy_version":"t"}');
insert into public.admins values ('00000000-0000-0000-0000-00000000000c');
insert into results select 'sign-up without acceptance is refused', expect_error($q$insert into auth.users (id,email,raw_user_meta_data) values (gen_random_uuid(),'x@example.com','{}')$q$);

set role authenticated;
set test.uid = '00000000-0000-0000-0000-00000000000a';
select public.set_handle('alice');
set test.uid = '00000000-0000-0000-0000-00000000000b';
insert into results select 'duplicate name refused', expect_error($q$select public.set_handle('alice')$q$);
select public.set_handle('bob');
set test.uid = '00000000-0000-0000-0000-00000000000a';
select public.send_message('bob', 'hello bob');
insert into results select 'direct insert refused', expect_error($q$insert into public.messages (sender,recipient,body) values (auth.uid(),auth.uid(),'x')$q$);
insert into results select 'empty message refused', expect_error($q$select public.send_message('bob','   ')$q$);
insert into results select 'cannot make self admin', expect_error($q$insert into public.admins values (auth.uid())$q$);
insert into results select 'non-admin cannot list users', expect_error($q$select * from public.admin_users()$q$);
insert into results select 'non-admin cannot switch sources', expect_error($q$select public.admin_set_config('buses',false)$q$);
insert into results select 'non-admin cannot read reports table', expect_error($q$select * from public.reports$q$);
insert into results select 'non-admin cannot write audit log', expect_error($q$select public.admin_audit('x','y')$q$);

set test.uid = '00000000-0000-0000-0000-00000000000b';
insert into results select 'recipient sees message and sender name', exists(select 1 from public.my_messages() where other = 'alice' and not mine);
select public.file_report(null, (select max(id) from public.my_messages()), 'rude message');
select public.set_block('alice', true);
insert into results select 'blocked sender hidden', not exists(select 1 from public.my_messages());
set test.uid = '00000000-0000-0000-0000-00000000000a';
insert into results select 'blocked sender cannot send', expect_error($q$select public.send_message('bob','again')$q$);
insert into results select 'cannot read others consent', (select count(*) from public.consents) = 1;
insert into results select 'cannot report a message not sent to you', expect_error($q$select public.file_report(null, 1, 'test reason')$q$);
select public.set_handle('alice2');

set test.uid = '00000000-0000-0000-0000-00000000000c';
select public.set_handle('carol');
insert into results select 'outsider sees no messages', not exists(select 1 from public.messages);
insert into results select 'outsider cannot resolve a name', public.handle_of('00000000-0000-0000-0000-00000000000a') is null;
insert into results select 'admin sees report with copy', exists(select 1 from public.admin_reports() where message_copy = 'hello bob');
insert into results select 'admin email is masked', exists(select 1 from public.admin_users() where email = 'al***@example.com');
select public.admin_resolve((select id from public.admin_reports() limit 1), 'resolved', true);
select public.admin_set_banned('00000000-0000-0000-0000-00000000000a', true);
insert into results select 'admin actions are logged', (public.admin_overview()->'log')::text like '%ban%';
set test.uid = '00000000-0000-0000-0000-00000000000a';
insert into results select 'removed message hidden', not exists(select 1 from public.my_messages());
insert into results select 'banned user cannot send', expect_error($q$select public.send_message('carol','hi')$q$);

set test.uid = '00000000-0000-0000-0000-00000000000b';
do $$ begin for i in 1..10 loop perform public.send_message('carol', 'n' || i); end loop; end $$;
insert into results select 'rate limit after 10 a minute', expect_error($q$select public.send_message('carol','11')$q$);
select public.set_choice('analytics', true, 't');
select public.set_choice('analytics', false, 't');

set role anon; set test.uid = '';
select public.count_event('app_open', '1.3.0');
select public.count_event('app_open', '1.3.0');
select public.count_event('evil<script>', '1.3.0');
insert into results select 'anon can read source switches', (select count(*) from public.app_config) = 3;
insert into results select 'anon cannot send', expect_error($q$select public.send_message('bob','x')$q$);
insert into results select 'anon cannot delete accounts', expect_error($q$select public.delete_my_account()$q$);
insert into results select 'anon cannot read messages', expect_error($q$select * from public.messages$q$);

set role authenticated; set test.uid = '00000000-0000-0000-0000-00000000000b';
select public.delete_my_account();
reset role;
insert into results select 'counts are aggregated and filtered', (select count(*) = 1 and sum(count) = 2 from public.usage_counts);
insert into results select 'deletion removes account, messages, consents, blocks',
  not exists(select 1 from auth.users where email='bob@example.com')
  and not exists(select 1 from public.messages where sender='00000000-0000-0000-0000-00000000000b' or recipient='00000000-0000-0000-0000-00000000000b')
  and not exists(select 1 from public.consent_choices) and not exists(select 1 from public.blocks)
  and not exists(select 1 from public.profiles where handle='bob');
insert into results select 'deletion is recorded', (select count(*) from public.deletion_log) = 1;
insert into results select 'report survives without the reporter', exists(select 1 from public.reports where reporter is null);
select case when ok then 'pass ' else 'FAIL ' end || name from results;
select count(*) filter (where ok) || '/' || count(*) || ' passed' from results;
