-- Additive Studio infrastructure management. The source is never switched by these APIs.
create table if not exists studio_private.database_settings (
  singleton boolean primary key default true check (singleton),
  capacity_bytes bigint check (capacity_bytes > 0),
  updated_at timestamptz not null default now()
);
insert into studio_private.database_settings(singleton) values(true) on conflict do nothing;

create table if not exists studio_private.database_backup_targets (
  project_ref text primary key check (project_ref ~ '^[a-z0-9]{20}$' and project_ref <> 'ucmjkynbsuwvaqtfzrcq'),
  label text not null check (char_length(label) between 1 and 80),
  schedule text not null default 'manual' check (schedule in ('manual','daily')),
  registered_at timestamptz not null default now(),
  registered_by uuid not null
);
create table if not exists studio_private.database_backup_runs (
  id uuid primary key default gen_random_uuid(),
  project_ref text not null references studio_private.database_backup_targets(project_ref),
  status text not null default 'requested' check (status in ('requested','running','snapshot_verified','failed')),
  requested_at timestamptz not null default now(),
  requested_by uuid,
  started_at timestamptz,
  finished_at timestamptz,
  manifest_sha256 text check(manifest_sha256 is null or manifest_sha256 ~ '^[a-f0-9]{64}$'),
  check (status <> 'snapshot_verified' or (manifest_sha256 is not null and finished_at is not null))
);
create unique index if not exists database_backup_one_pending
  on studio_private.database_backup_runs(project_ref) where status in ('requested','running');
create index if not exists database_backup_recent
  on studio_private.database_backup_runs(project_ref, requested_at desc);
alter table studio_private.database_settings enable row level security;
alter table studio_private.database_backup_targets enable row level security;
alter table studio_private.database_backup_runs enable row level security;
revoke all on studio_private.database_settings,studio_private.database_backup_targets,studio_private.database_backup_runs from public,anon,authenticated;

-- One checked privileged helper in the existing non-exposed schema. Return aggregates
-- and non-secret project references only. Never accept credentials or arbitrary SQL.
create or replace function studio_private.database_management(p_action text, p_payload jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  v_ref text; v_label text; v_schedule text; v_capacity bigint; v_size bigint;
  v_content bigint; v_auth bigint; v_storage bigint; v_media numeric; v_unknown bigint;
begin
  if auth.uid() is null or not studio_private.has_studio_role('super_admin') then
    raise exception 'Super Admin authorization required' using errcode='42501';
  end if;
  if p_action = 'capacity' then
    if p_payload->>'capacity_bytes' is null then v_capacity := null;
    else
      v_capacity := (p_payload->>'capacity_bytes')::bigint;
      if v_capacity <= 0 then raise exception 'Capacity must be positive' using errcode='22023'; end if;
    end if;
    update studio_private.database_settings set capacity_bytes=v_capacity, updated_at=now() where singleton;
    insert into public.studio_audit_logs(actor_id,action,entity_type,metadata)
      values(auth.uid(),'database_capacity_set','database',jsonb_build_object('capacity_bytes',v_capacity));
  elsif p_action = 'register' then
    v_ref := lower(btrim(coalesce(p_payload->>'project_ref','')));
    v_label := btrim(coalesce(p_payload->>'label',''));
    v_schedule := coalesce(p_payload->>'schedule','manual');
    if v_ref !~ '^[a-z0-9]{20}$' or v_ref='ucmjkynbsuwvaqtfzrcq'
      or char_length(v_label) not between 1 and 80 or v_schedule not in ('manual','daily') then
      raise exception 'Enter a separate Supabase project reference, label and valid schedule' using errcode='22023';
    end if;
    insert into studio_private.database_backup_targets(project_ref,label,schedule,registered_by) values(v_ref,v_label,v_schedule,auth.uid())
      on conflict(project_ref) do update set label=excluded.label,schedule=excluded.schedule;
    insert into public.studio_audit_logs(actor_id,action,entity_type,entity_id,metadata)
      values(auth.uid(),'database_target_registered','database_backup',v_ref,jsonb_build_object('schedule',v_schedule));
  elsif p_action = 'request' then
    v_ref := p_payload->>'project_ref';
    if not exists(select 1 from studio_private.database_backup_targets where project_ref=v_ref) then
      raise exception 'Register the backup destination first' using errcode='22023';
    end if;
    insert into studio_private.database_backup_runs(project_ref,requested_by) values(v_ref,auth.uid())
      on conflict(project_ref) where status in ('requested','running') do nothing;
    if found then
      insert into public.studio_audit_logs(actor_id,action,entity_type,entity_id)
        values(auth.uid(),'database_backup_requested','database_backup',v_ref);
    end if;
  elsif p_action <> 'overview' or p_action is null then
    raise exception 'Unsupported database management action' using errcode='22023';
  end if;

  select pg_database_size(current_database()) into v_size;
  select coalesce(sum(pg_total_relation_size(c.oid)) filter(where n.nspname in ('public','studio_private')),0),
    coalesce(sum(pg_total_relation_size(c.oid)) filter(where n.nspname='auth'),0),
    coalesce(sum(pg_total_relation_size(c.oid)) filter(where n.nspname='storage'),0)
    into v_content,v_auth,v_storage
    from pg_catalog.pg_class c join pg_catalog.pg_namespace n on n.oid=c.relnamespace
    where c.relkind in ('r','m') and n.nspname in ('public','studio_private','auth','storage');
  select coalesce(sum(case when metadata->>'size' ~ '^[0-9]{1,20}$' then (metadata->>'size')::numeric else 0 end),0),
    count(*) filter(where metadata->>'size' is null or metadata->>'size' !~ '^[0-9]{1,20}$')
    into v_media,v_unknown from storage.objects;
  select capacity_bytes into v_capacity from studio_private.database_settings where singleton;
  return jsonb_build_object(
    'database_bytes',v_size,'capacity_bytes',v_capacity,
    'content_bytes',v_content,'auth_bytes',v_auth,'storage_metadata_bytes',v_storage,
    'other_bytes',greatest(0,v_size-v_content-v_auth-v_storage),
    'media_bytes',v_media,'media_unknown_objects',v_unknown,'measured_at',clock_timestamp(),
    'targets',coalesce((select jsonb_agg(jsonb_build_object(
      'project_ref',t.project_ref,'label',t.label,'schedule',t.schedule,'registered_at',t.registered_at,
      'last_status',coalesce(r.status,'registered'),'last_requested_at',r.requested_at,
      'last_verified_at',(select max(v.finished_at) from studio_private.database_backup_runs v where v.project_ref=t.project_ref and v.status='snapshot_verified')
    ) order by t.registered_at desc)
      from studio_private.database_backup_targets t
      left join lateral (select * from studio_private.database_backup_runs where project_ref=t.project_ref order by requested_at desc limit 1) r on true),'[]'::jsonb)
  );
end $$;
revoke all on function studio_private.database_management(text,jsonb) from public,anon,authenticated;
grant execute on function studio_private.database_management(text,jsonb) to authenticated;
create or replace function public.studio_database_management(p_action text default 'overview', p_payload jsonb default '{}'::jsonb)
returns jsonb language sql security invoker set search_path='' as $$
  select studio_private.database_management(p_action,p_payload)
$$;
revoke all on function public.studio_database_management(text,jsonb) from public,anon,authenticated;
grant execute on function public.studio_database_management(text,jsonb) to authenticated;
