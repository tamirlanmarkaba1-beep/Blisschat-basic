-- blisschat: сообщения и сигналы звонков в Supabase.
-- Выполните целиком в Supabase → SQL Editor (автоперевод страницы в браузере выключите).
-- Доступ определяет токен, который выдаёт Cloudflare Worker (/supabase-token): в нём списки чатов пользователя:
--   r = чаты, которые он читает; nw = каналы, где он только подписчик (писать нельзя); p = его публичные каналы; o = чаты, которыми он владеет.

create or replace function public.claim_list(k text) returns text[]
language sql stable as $$
  select coalesce(array(select jsonb_array_elements_text(coalesce(auth.jwt() -> k, '[]'::jsonb))), '{}'::text[])
$$;

create or replace function public.me() returns text
language sql stable as $$ select auth.jwt() ->> 'sub' $$;

/* ------------------------------------------------------------ messages */
create table if not exists public.messages (
  id text primary key,                       -- "0000000000000_xxxxxxxx": время + случайная часть, сортируется по времени
  chat_id text not null,
  sender_id text not null,
  ct text not null default '',
  a text not null default '',
  b text not null default '',
  ts bigint not null,
  read_by text[] not null default '{}',
  reactions jsonb not null default '{}'::jsonb,
  deleted boolean not null default false,
  pub boolean not null default false         -- пост публичного канала: виден всем вошедшим
);
create index if not exists messages_chat_id_idx on public.messages (chat_id, id);
alter table public.messages enable row level security;

drop policy if exists messages_select on public.messages;
create policy messages_select on public.messages for select to authenticated
  using (pub or chat_id = any (public.claim_list('r')));

drop policy if exists messages_insert on public.messages;
create policy messages_insert on public.messages for insert to authenticated
  with check (
    sender_id = public.me()
    and chat_id = any (public.claim_list('r'))
    and not (chat_id = any (public.claim_list('nw')))
    and deleted = false
    and (not pub or chat_id = any (public.claim_list('p')))
  );
-- изменять и удалять строки напрямую нельзя: только через функции ниже
revoke update, delete on public.messages from authenticated, anon;

create or replace function public.mark_read(p_chat text, p_ids text[]) returns void
language sql security definer set search_path = public as $$
  update public.messages
     set read_by = array_append(read_by, public.me())
   where chat_id = p_chat and id = any (p_ids)
     and (pub or p_chat = any (public.claim_list('r')))
     and not (public.me() = any (read_by))
$$;

create or replace function public.react(p_chat text, p_id text, p_emoji text) returns void
language sql security definer set search_path = public as $$
  update public.messages
     set reactions = case when p_emoji is null or p_emoji = '' then reactions - public.me()
                          else jsonb_set(reactions, array[public.me()], to_jsonb(p_emoji), true) end
   where chat_id = p_chat and id = p_id and deleted = false
     and (pub or p_chat = any (public.claim_list('r')))
$$;

-- удалить у всех: автор сообщения или владелец чата
create or replace function public.delete_message(p_chat text, p_id text) returns void
language sql security definer set search_path = public as $$
  update public.messages
     set deleted = true, ct = '', a = '', b = '', reactions = '{}'::jsonb
   where chat_id = p_chat and id = p_id
     and (sender_id = public.me() or p_chat = any (public.claim_list('o')))
$$;

-- удалить весь чат: только владелец
create or replace function public.purge_chat(p_chat text) returns void
language sql security definer set search_path = public as $$
  delete from public.messages where chat_id = p_chat and p_chat = any (public.claim_list('o'))
$$;

/* ------------------------------------------------------------ звонок 1 на 1: кандидаты ICE */
create table if not exists public.call_cands (
  id bigint generated always as identity primary key,
  call_id text not null,
  from_uid text not null,
  to_uid text not null,
  ct text not null,
  ts bigint not null
);
create index if not exists call_cands_idx on public.call_cands (call_id, id);
alter table public.call_cands enable row level security;
drop policy if exists call_cands_select on public.call_cands;
create policy call_cands_select on public.call_cands for select to authenticated using (to_uid = public.me() or from_uid = public.me());
drop policy if exists call_cands_insert on public.call_cands;
create policy call_cands_insert on public.call_cands for insert to authenticated with check (from_uid = public.me());
drop policy if exists call_cands_delete on public.call_cands;
create policy call_cands_delete on public.call_cands for delete to authenticated using (to_uid = public.me() or from_uid = public.me());

/* ------------------------------------------------------------ групповой звонок */
create table if not exists public.group_calls (
  chat_id text primary key,
  active boolean not null default false,
  started_by text,
  started_at bigint,
  participants jsonb not null default '{}'::jsonb   -- { uid: время последнего сигнала жизни }
);
alter table public.group_calls enable row level security;
drop policy if exists group_calls_select on public.group_calls;
create policy group_calls_select on public.group_calls for select to authenticated using (chat_id = any (public.claim_list('r')));
revoke insert, update, delete on public.group_calls from authenticated, anon;

create or replace function public.gc_join(p_chat text, p_now bigint) returns void
language plpgsql security definer set search_path = public as $$
begin
  if not (p_chat = any (public.claim_list('r'))) then raise exception 'not a member'; end if;
  insert into public.group_calls as g (chat_id, active, started_by, started_at, participants)
  values (p_chat, true, public.me(), p_now, jsonb_build_object(public.me(), p_now))
  on conflict (chat_id) do update
    set active = true,
        participants = g.participants || jsonb_build_object(public.me(), p_now);
end $$;

create or replace function public.gc_beat(p_chat text, p_now bigint) returns void
language sql security definer set search_path = public as $$
  update public.group_calls
     set participants = participants || jsonb_build_object(public.me(), p_now)
   where chat_id = p_chat and p_chat = any (public.claim_list('r'))
$$;

create or replace function public.gc_leave(p_chat text) returns void
language sql security definer set search_path = public as $$
  update public.group_calls
     set participants = participants - public.me(),
         active = ((participants - public.me()) <> '{}'::jsonb)
   where chat_id = p_chat and p_chat = any (public.claim_list('r'))
$$;

create table if not exists public.group_signals (
  id bigint generated always as identity primary key,
  chat_id text not null,
  from_uid text not null,
  to_uid text not null,
  type text not null,
  data text not null default '',
  ts bigint not null
);
create index if not exists group_signals_idx on public.group_signals (to_uid, id);
alter table public.group_signals enable row level security;
drop policy if exists group_signals_select on public.group_signals;
create policy group_signals_select on public.group_signals for select to authenticated using (to_uid = public.me());
drop policy if exists group_signals_insert on public.group_signals;
create policy group_signals_insert on public.group_signals for insert to authenticated
  with check (from_uid = public.me() and chat_id = any (public.claim_list('r')));
drop policy if exists group_signals_delete on public.group_signals;
create policy group_signals_delete on public.group_signals for delete to authenticated using (to_uid = public.me());

/* ------------------------------------------------------------ права */
grant usage on schema public to authenticated;
grant select, insert on public.messages to authenticated;
grant select, insert, delete on public.call_cands to authenticated;
grant usage, select on all sequences in schema public to authenticated;
grant select on public.group_calls to authenticated;
grant select, insert, delete on public.group_signals to authenticated;
grant execute on function public.mark_read(text, text[]) to authenticated;
grant execute on function public.react(text, text, text) to authenticated;
grant execute on function public.delete_message(text, text) to authenticated;
grant execute on function public.purge_chat(text) to authenticated;
grant execute on function public.gc_join(text, bigint) to authenticated;
grant execute on function public.gc_beat(text, bigint) to authenticated;
grant execute on function public.gc_leave(text) to authenticated;
grant execute on function public.claim_list(text) to authenticated;
grant execute on function public.me() to authenticated;
