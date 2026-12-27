create table if not exists public.devices (
  device_id text primary key,
  display_name text not null,
  created_at bigint not null,
  last_seen_at bigint not null
);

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

create index if not exists locations_device_ts_idx
  on public.locations (device_id, ts desc nulls last, id desc);

create index if not exists notifications_device_post_idx
  on public.notifications (device_id, post_time desc nulls last, id desc);

create or replace view public.device_overview as
select
  d.device_id,
  d.display_name,
  d.created_at,
  d.last_seen_at,
  (select count(*) from public.locations l where l.device_id = d.device_id) as locations,
  (select count(*) from public.notifications n where n.device_id = d.device_id) as notifications,
  ll.id as ll_id,
  ll.ts as ll_ts,
  ll.lat as ll_lat,
  ll.lon as ll_lon,
  ll.accuracy as ll_accuracy,
  ll.altitude as ll_altitude,
  ll.speed as ll_speed,
  ll.provider as ll_provider
from public.devices d
left join lateral (
  select id, ts, lat, lon, accuracy, altitude, speed, provider
  from public.locations
  where device_id = d.device_id
  order by ts desc nulls last, id desc
  limit 1
) ll on true;

alter table public.devices enable row level security;
alter table public.locations enable row level security;
alter table public.notifications enable row level security;

revoke all on public.devices, public.locations, public.notifications from anon, authenticated;
revoke all on public.device_overview from anon, authenticated;

grant all on public.devices, public.locations, public.notifications to service_role;
grant select on public.device_overview to service_role;
