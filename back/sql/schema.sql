create table if not exists public.devices (
  device_id text primary key,
  display_name text not null,
  created_at bigint not null,
  last_seen_at bigint not null,
  capture_interval_minutes integer,
  collection_interval_minutes integer,
  sync_interval_minutes integer,
  photo_interval_minutes integer,
  photo_camera text,
  config_updated_at bigint
);

alter table public.devices
  add column if not exists capture_interval_minutes integer,
  add column if not exists collection_interval_minutes integer,
  add column if not exists sync_interval_minutes integer,
  add column if not exists photo_interval_minutes integer,
  add column if not exists photo_camera text,
  add column if not exists config_updated_at bigint;

alter table public.devices
  drop column if exists photos_enabled;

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

create table if not exists public.usage_events (
  device_id text not null,
  id bigint not null,
  ts bigint,
  type text,
  package_name text,
  app_label text,
  class_name text,
  received_at bigint not null,
  payload jsonb not null,
  primary key (device_id, id)
);

create table if not exists public.device_context (
  device_id text not null,
  id bigint not null,
  ts bigint,
  battery_pct integer,
  charging boolean not null default false,
  transport text,
  ssid text,
  bssid text,
  public_ip text,
  received_at bigint not null,
  payload jsonb not null,
  primary key (device_id, id)
);

create table if not exists public.call_logs (
  device_id text not null,
  id bigint not null,
  ts bigint,
  number text,
  cached_name text,
  type text,
  duration_s integer,
  received_at bigint not null,
  payload jsonb not null,
  primary key (device_id, id)
);

create table if not exists public.contacts (
  device_id text not null,
  phone text not null,
  display_name text,
  snapshot_id text not null,
  received_at bigint not null,
  primary key (device_id, phone)
);

create index if not exists locations_device_ts_idx
  on public.locations (device_id, ts desc nulls last, id desc);

create index if not exists usage_events_device_ts_idx
  on public.usage_events (device_id, ts desc nulls last, id desc);

create index if not exists device_context_device_ts_idx
  on public.device_context (device_id, ts desc nulls last, id desc);

create index if not exists call_logs_device_ts_idx
  on public.call_logs (device_id, ts desc nulls last, id desc);

create index if not exists contacts_device_name_idx
  on public.contacts (device_id, display_name);

create index if not exists notifications_device_post_idx
  on public.notifications (device_id, post_time desc nulls last, id desc);

create index if not exists photos_device_ts_idx
  on public.photos (device_id, ts desc nulls last, id desc);

alter table public.devices enable row level security;
alter table public.locations enable row level security;
alter table public.notifications enable row level security;
alter table public.photos enable row level security;
alter table public.usage_events enable row level security;
alter table public.device_context enable row level security;
alter table public.call_logs enable row level security;
alter table public.contacts enable row level security;

revoke all on public.devices, public.locations, public.notifications, public.photos, public.usage_events, public.device_context, public.call_logs, public.contacts from anon, authenticated;

grant all on public.devices, public.locations, public.notifications, public.photos, public.usage_events, public.device_context, public.call_logs, public.contacts to service_role;

insert into storage.buckets (id, name, public)
values ('photos', 'photos', false)
on conflict (id) do nothing;

notify pgrst, 'reload schema';
