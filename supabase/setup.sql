-- Выполните один раз: Supabase → SQL Editor → New query → вставить → Run.
-- Создаёт публичное хранилище «videos» (до 100 МБ на файл, только видео и картинки) и разрешает приложению загружать файлы.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('videos', 'videos', true, 104857600, array['video/mp4', 'image/jpeg', 'image/png', 'image/gif', 'image/webp'])
on conflict (id) do update set public = true, file_size_limit = 104857600, allowed_mime_types = array['video/mp4', 'image/jpeg', 'image/png', 'image/gif', 'image/webp'];

drop policy if exists "blisschat upload" on storage.objects;
create policy "blisschat upload" on storage.objects for insert to anon, authenticated with check (bucket_id = 'videos');

drop policy if exists "blisschat read" on storage.objects;
create policy "blisschat read" on storage.objects for select to anon, authenticated using (bucket_id = 'videos');
