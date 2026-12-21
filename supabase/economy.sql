-- Bliss coins, the shop, New Year cases, equipped items and profile banners.
-- Run the whole file once in Supabase -> SQL Editor (turn the browser's auto-translate OFF).
-- Everything is decided here, in the database: the app can only call the functions below, it cannot write the tables.
-- Needs the Cloudflare Worker with the "adm" claim (see worker.js) so that the admin functions know who the admin is.

create table if not exists public.wallets (
  uid text primary key,
  coins bigint not null default 0,
  owned text[] not null default '{}',
  nick_color text not null default '',
  banner_url text not null default '',
  banner_type text not null default '',
  banner_thumb text not null default '',
  cases bigint not null default 0,
  ev_frame boolean not null default false,
  garland_target text not null default '',
  ev_bubble boolean not null default false,
  updated_at timestamptz not null default now()
);

create table if not exists public.channel_banners (
  owner text not null,
  chat_id text not null,
  url text not null default '',
  type text not null default '',
  thumb text not null default '',
  primary key (owner, chat_id)
);

create table if not exists public.coin_log (
  key text primary key,
  from_uid text not null,
  to_uid text not null,
  amount int not null,
  at timestamptz not null default now()
);

alter table public.wallets enable row level security;
alter table public.channel_banners enable row level security;
alter table public.coin_log enable row level security;

drop policy if exists wallets_read on public.wallets;
create policy wallets_read on public.wallets for select to authenticated using (true);
drop policy if exists banners_read on public.channel_banners;
create policy banners_read on public.channel_banners for select to authenticated using (true);
-- coin_log: no policy = nobody can read it from the app

grant select on public.wallets, public.channel_banners to authenticated;

create or replace function public.w_me() returns text language sql stable as $$ select auth.jwt() ->> 'sub' $$;
create or replace function public.w_adm() returns boolean language sql stable as $$ select coalesce((auth.jwt() ->> 'adm')::boolean, false) $$;

-- keep in sync with Shop.kt
create or replace function public.w_price(p_item text) returns bigint language sql immutable as $$
  select case p_item
    when 'nick_red' then 600 when 'nick_orange' then 600
    when 'nick_green' then 900 when 'nick_cyan' then 900
    when 'nick_violet' then 1200 when 'nick_pink' then 1200
    when 'nick_gold' then 2500 when 'nick_rainbow' then 6000
    when 'banner_photo' then 3000 when 'banner_video' then 8000
    when 'premium' then 50000
    else 0 end
$$;

-- keep in sync with EventItem
create or replace function public.w_refund(p_item text) returns bigint language sql immutable as $$
  select case p_item when 'ev_snow' then 100 when 'ev_garland' then 250 when 'ev_frame' then 500 when 'ev_theme' then 2500 when 'ev_bubble' then 6000 else 0 end
$$;

create or replace function public.w_ensure(p_uid text) returns void language sql security definer set search_path = public as $$
  insert into wallets(uid) values (p_uid) on conflict (uid) do nothing
$$;
revoke all on function public.w_ensure(text) from public, anon, authenticated;

create or replace function public.w_buy(p_item text) returns void language plpgsql security definer set search_path = public as $$
declare me text := w_me(); price bigint := w_price(p_item); r wallets;
begin
  if me is null then raise exception 'Вы не вошли'; end if;
  if price = 0 then raise exception 'Такого товара нет'; end if;
  perform w_ensure(me);
  select * into r from wallets where uid = me for update;
  if p_item = any(r.owned) then raise exception 'Уже куплено'; end if;
  if r.coins < price then raise exception 'Не хватает коинов: нужно %, у вас %', price, r.coins; end if;
  update wallets set coins = coins - price, owned = owned || p_item, updated_at = now() where uid = me;
end $$;

create or replace function public.w_equip_nick(p_color text) returns void language plpgsql security definer set search_path = public as $$
declare me text := w_me(); r wallets;
begin
  if me is null then raise exception 'Вы не вошли'; end if;
  perform w_ensure(me);
  select * into r from wallets where uid = me;
  if p_color <> '' and not (p_color = any(r.owned) and p_color like 'nick\_%') then raise exception 'Этот стиль не куплен'; end if;
  update wallets set nick_color = p_color, updated_at = now() where uid = me;
end $$;

create or replace function public.w_set_banner(p_url text, p_type text, p_thumb text) returns void language plpgsql security definer set search_path = public as $$
declare me text := w_me(); r wallets;
begin
  if me is null then raise exception 'Вы не вошли'; end if;
  perform w_ensure(me);
  select * into r from wallets where uid = me;
  if p_url <> '' then
    if p_type = 'video' and not ('banner_video' = any(r.owned)) then raise exception 'Для видео-баннера нужна покупка'; end if;
    if p_type = 'image' and not ('banner_photo' = any(r.owned) or 'banner_video' = any(r.owned)) then raise exception 'Сначала купите баннер в магазине'; end if;
    if p_type not in ('image', 'video') then raise exception 'Неверный тип баннера'; end if;
  end if;
  update wallets set banner_url = p_url, banner_type = case when p_url = '' then '' else p_type end,
    banner_thumb = case when p_url = '' then '' else p_thumb end, updated_at = now() where uid = me;
end $$;

create or replace function public.w_set_channel_banner(p_chat text, p_url text, p_type text, p_thumb text) returns void language plpgsql security definer set search_path = public as $$
declare me text := w_me(); r wallets;
begin
  if me is null then raise exception 'Вы не вошли'; end if;
  perform w_ensure(me);
  select * into r from wallets where uid = me;
  if p_url = '' then
    delete from channel_banners where owner = me and chat_id = p_chat;
    return;
  end if;
  if p_type = 'video' and not ('banner_video' = any(r.owned)) then raise exception 'Для видео-баннера нужна покупка'; end if;
  if p_type = 'image' and not ('banner_photo' = any(r.owned) or 'banner_video' = any(r.owned)) then raise exception 'Сначала купите баннер в магазине'; end if;
  if p_type not in ('image', 'video') then raise exception 'Неверный тип баннера'; end if;
  insert into channel_banners(owner, chat_id, url, type, thumb) values (me, p_chat, p_url, p_type, p_thumb)
  on conflict (owner, chat_id) do update set url = excluded.url, type = excluded.type, thumb = excluded.thumb;
end $$;

-- New Year items worn by the user; NULL = leave as it is
create or replace function public.w_equip_event(p_frame boolean default null, p_bubble boolean default null, p_garland text default null) returns void language plpgsql security definer set search_path = public as $$
declare me text := w_me(); r wallets;
begin
  if me is null then raise exception 'Вы не вошли'; end if;
  perform w_ensure(me);
  select * into r from wallets where uid = me;
  if p_frame is true and not ('ev_frame' = any(r.owned)) then raise exception 'Рамки нет'; end if;
  if p_bubble is true and not ('ev_bubble' = any(r.owned)) then raise exception 'Пузыря нет'; end if;
  if p_garland is not null and p_garland <> '' and not ('ev_garland' = any(r.owned)) then raise exception 'Гирлянды нет'; end if;
  update wallets set
    ev_frame = coalesce(p_frame, ev_frame),
    ev_bubble = coalesce(p_bubble, ev_bubble),
    garland_target = coalesce(p_garland, garland_target),
    updated_at = now()
  where uid = me;
end $$;

-- Opens one case. Every item has the same chance (20 %). Only the admin may force the result (p_forced).
create or replace function public.w_open_case(p_forced text default null) returns jsonb language plpgsql security definer set search_path = public as $$
declare
  me text := w_me(); r wallets; item text; dup boolean;
  items text[] := array['ev_snow', 'ev_garland', 'ev_frame', 'ev_theme', 'ev_bubble'];
begin
  if me is null then raise exception 'Вы не вошли'; end if;
  perform w_ensure(me);
  select * into r from wallets where uid = me for update;
  if r.cases <= 0 then raise exception 'Нет кейсов'; end if;
  item := items[1 + floor(random() * 5)::int];
  if p_forced is not null and p_forced = any(items) and w_adm() then item := p_forced; end if;
  dup := item = any(r.owned);
  if dup then
    update wallets set cases = cases - 1, coins = coins + w_refund(item), updated_at = now() where uid = me;
  else
    update wallets set cases = cases - 1, owned = owned || item, updated_at = now() where uid = me;
  end if;
  return jsonb_build_object('item', item, 'dup', dup);
end $$;

-- Coins for likes and comments. One payment per (kind, video, person); at most 60 coins a day per person.
create or replace function public.w_reward(p_kind text, p_ref text, p_target text) returns void language plpgsql security definer set search_path = public as $$
declare me text := w_me(); v_amt int; k text; n int; day_sum int;
begin
  if me is null or p_target is null or p_target = '' then return; end if;
  v_amt := case p_kind when 'like' then 1 when 'comment' then 2 when 'mycomment' then 1 else 0 end;
  if v_amt = 0 then return; end if;
  if p_kind = 'mycomment' then p_target := me; elsif p_target = me then return; end if;
  k := p_kind || '_' || p_ref || '_' || me;
  -- whatever the kind, one person can hand out (or earn for himself) at most 60 coins a day
  select coalesce(sum(c.amount), 0) into day_sum from coin_log c where c.from_uid = me and c.at > now() - interval '1 day';
  if day_sum >= 60 then return; end if;
  insert into coin_log(key, from_uid, to_uid, amount) values (k, me, p_target, v_amt) on conflict (key) do nothing;
  get diagnostics n = row_count;
  if n = 0 then return; end if;
  perform w_ensure(p_target);
  update wallets set coins = coins + v_amt, updated_at = now() where uid = p_target;
end $$;

-- admin only ----------------------------------------------------------------
create or replace function public.w_admin_coins(p_uid text, p_amount bigint) returns void language plpgsql security definer set search_path = public as $$
begin
  if not w_adm() then raise exception 'Только для админа'; end if;
  perform w_ensure(p_uid);
  update wallets set coins = greatest(0, coins + p_amount), updated_at = now() where uid = p_uid;
end $$;

create or replace function public.w_admin_item(p_uid text, p_item text, p_give boolean) returns void language plpgsql security definer set search_path = public as $$
begin
  if not w_adm() then raise exception 'Только для админа'; end if;
  perform w_ensure(p_uid);
  if p_give then
    update wallets set owned = case when p_item = any(owned) then owned else owned || p_item end, updated_at = now() where uid = p_uid;
  else
    update wallets set owned = array_remove(owned, p_item), updated_at = now() where uid = p_uid;
  end if;
end $$;

create or replace function public.w_admin_cases(p_uids text[], p_count bigint) returns int language plpgsql security definer set search_path = public as $$
declare n int;
begin
  if not w_adm() then raise exception 'Только для админа'; end if;
  insert into wallets(uid, cases) select u, greatest(0, p_count) from unnest(p_uids) as u
  on conflict (uid) do update set cases = greatest(0, wallets.cases + p_count), updated_at = now();
  get diagnostics n = row_count;
  return n;
end $$;

-- One-time move of the old balances from Firestore (rows that already exist are left alone).
create or replace function public.w_admin_import(p_rows jsonb) returns int language plpgsql security definer set search_path = public as $$
declare n int;
begin
  if not w_adm() then raise exception 'Только для админа'; end if;
  insert into wallets(uid, coins, owned, nick_color, banner_url, banner_type, banner_thumb, cases, ev_frame, garland_target, ev_bubble)
  select x->>'uid', coalesce((x->>'coins')::bigint, 0),
         coalesce(array(select jsonb_array_elements_text(coalesce(x->'owned', '[]'::jsonb))), '{}'::text[]),
         coalesce(x->>'nick', ''), coalesce(x->>'bannerUrl', ''), coalesce(x->>'bannerType', ''), coalesce(x->>'bannerThumb', ''),
         coalesce((x->>'cases')::bigint, 0), coalesce((x->>'evFrame')::boolean, false), coalesce(x->>'garland', ''), coalesce((x->>'evBubble')::boolean, false)
  from jsonb_array_elements(p_rows) as x
  where coalesce(x->>'uid', '') <> ''
  on conflict (uid) do nothing;
  get diagnostics n = row_count;
  return n;
end $$;

revoke execute on function
  public.w_buy(text), public.w_equip_nick(text), public.w_set_banner(text, text, text), public.w_set_channel_banner(text, text, text, text),
  public.w_equip_event(boolean, boolean, text), public.w_open_case(text), public.w_reward(text, text, text),
  public.w_admin_coins(text, bigint), public.w_admin_item(text, text, boolean), public.w_admin_cases(text[], bigint), public.w_admin_import(jsonb)
from public, anon;

grant execute on function
  public.w_buy(text), public.w_equip_nick(text), public.w_set_banner(text, text, text), public.w_set_channel_banner(text, text, text, text),
  public.w_equip_event(boolean, boolean, text), public.w_open_case(text), public.w_reward(text, text, text),
  public.w_admin_coins(text, bigint), public.w_admin_item(text, text, boolean), public.w_admin_cases(text[], bigint), public.w_admin_import(jsonb)
to authenticated;

notify pgrst, 'reload schema';
