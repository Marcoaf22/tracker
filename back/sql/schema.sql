create table if not exists public.devices (
  device_id text primary key,
  display_name text not null,
  created_at bigint not null,
  last_seen_at bigint not null,
  capture_interval_minutes integer,
  sync_interval_minutes integer,
  photo_interval_minutes integer,
  photos_enabled boolean,
  photo_camera text,
  config_updated_at bigint
);

alter table public.devices
  add column if not exists capture_interval_minutes integer,
  add column if not exists sync_interval_minutes integer,
  add column if not exists photo_interval_minutes integer,
  add column if not exists photos_enabled boolean,
  add column if not exists photo_camera text,
  add column if not exists config_updated_at bigint;

create table if not exists public.locations (
  device_id text not null,
  id bigint not null,
  ts bigint,
  lat double precision,
  lon double precision,
  accuracy double precision,
  altitude double precision,
  speed double precision,
  provider text,
  received_at bigint not null,
  payload jsonb not null,
  primary key (device_id, id)
);

create table if not exists public.notifications (
  device_id text not null,
  id bigint not null,
  "key" text,
  package_name text,
  app_label text,
  title text,
  "text" text,
  big_text text,
  text_lines text,
  sub_text text,
  category text,
  post_time bigint,
  logged_at bigint,
  ongoing boolean not null default false,
  received_at bigint not null,
  payload jsonb not null,
  primary key (device_id, id)
);

create table if not exists public.photos (
  device_id text not null,
  id bigint not null,
  ts bigint,
  camera text,
  storage_path text not null,
  mime_type text not null default 'image/jpeg',
  width integer,
  height integer,
  size_bytes integer,
  received_at bigint not null,
  primary key (device_id, id)
);

create index if not exists locations_device_ts_idx
  on public.locations (device_id, ts desc nulls last, id desc);

create index if not exists notifications_device_post_idx
  on public.notifications (device_id, post_time desc nulls last, id desc);

create index if not exists photos_device_ts_idx
  on public.photos (device_id, ts desc nulls last, id desc);

alter table public.devices enable row level security;
alter table public.locations enable row level security;
alter table public.notifications enable row level security;
alter table public.photos enable row level security;

revoke all on public.devices, public.locations, public.notifications, public.photos from anon, authenticated;

grant all on public.devices, public.locations, public.notifications, public.photos to service_role;

insert into storage.buckets (id, name, public)
values ('photos', 'photos', false)
on conflict (id) do nothing;

notify pgrst, 'reload schema';
