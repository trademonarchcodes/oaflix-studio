-- Secure registry for additional OAFLIX Supabase projects.
-- Credentials are written to Supabase Vault and are never returned by any RPC.
create extension if not exists supabase_vault with schema vault;

create table if not exists studio_private.managed_databases (
  id uuid primary key default gen_random_uuid(),
  project_ref text not null unique check (project_ref ~ '^[a-z0-9]{20}$'),
  label text not null check (char_length(label) between 1 and 80),
  project_url text not null check (project_url ~ '^https://[a-z0-9]{20}\\.supabase\\.co/?$'),
  anon_key_secret_id uuid not null,
  service_role_secret_id uuid not null,
  database_password_secret_id uuid not null,
  routing_mode text not null default 'manual' check (routing_mode in ('manual','automatic')),
  status text not null default 'pending_provisioning'
    check (status in ('pending_provisioning','provisioning','ready','disabled','failed')),
  capacity_bytes bigint check (capacity_bytes is null or capacity_bytes > 0),
  last_health_check_at timestamptz,
  last_error_code text,
  created_by uuid not null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists managed_databases_status_idx
  on studio_private.managed_databases(status, created_at desc);
alter table studio_private.managed_databases enable row level security;
revoke all on studio_private.managed_databases from public, anon, authenticated;

create or replace function public.studio_database_expansion(
  p_action text default 'list',
  p_payload jsonb default '{}'::jsonb
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_ref text;
  v_label text;
  v_url text;
  v_anon text;
  v_service text;
  v_password text;
  v_mode text;
  v_id uuid;
  v_anon_id uuid;
  v_service_id uuid;
  v_password_id uuid;
begin
  if auth.uid() is null or not studio_private.has_studio_role('super_admin') then
    raise exception 'Super Admin authorization required' using errcode='42501';
  end if;

  if p_action = 'register' then
    v_label := btrim(coalesce(p_payload->>'label',''));
    v_url := lower(rtrim(btrim(coalesce(p_payload->>'project_url','')),'/'));
    v_ref := lower(btrim(coalesce(p_payload->>'project_ref','')));
    v_anon := btrim(coalesce(p_payload->>'anon_key',''));
    v_service := btrim(coalesce(p_payload->>'service_role_key',''));
    v_password := coalesce(p_payload->>'database_password','');
    v_mode := coalesce(p_payload->>'routing_mode','manual');

    if char_length(v_label) not between 1 and 80
      or v_ref !~ '^[a-z0-9]{20}$'
      or v_url <> 'https://' || v_ref || '.supabase.co'
      or char_length(v_anon) < 20 or char_length(v_service) < 20
      or char_length(v_password) < 8
      or v_mode not in ('manual','automatic') then
      raise exception 'Enter a valid project URL/ref, keys, database password and routing mode' using errcode='22023';
    end if;
    if v_ref = 'ucmjkynbsuwvaqtfzrcq' then
      raise exception 'The primary OAFLIX database cannot be registered as an additional database' using errcode='22023';
    end if;
    if exists(select 1 from studio_private.managed_databases where project_ref=v_ref) then
      raise exception 'This Supabase project is already registered' using errcode='23505';
    end if;

    -- Vault stores encrypted secrets. Secret values are not included in return payloads.
    v_anon_id := vault.create_secret(v_anon, 'oaflix-db-'||v_ref||'-anon', 'OAFLIX managed database anon key');
    v_service_id := vault.create_secret(v_service, 'oaflix-db-'||v_ref||'-service-role', 'OAFLIX managed database service role key');
    v_password_id := vault.create_secret(v_password, 'oaflix-db-'||v_ref||'-password', 'OAFLIX managed database password');

    insert into studio_private.managed_databases(
      project_ref,label,project_url,anon_key_secret_id,service_role_secret_id,
      database_password_secret_id,routing_mode,created_by
    ) values (
      v_ref,v_label,v_url,v_anon_id,v_service_id,v_password_id,v_mode,auth.uid()
    ) returning id into v_id;

    insert into public.studio_audit_logs(actor_id,action,entity_type,entity_id,metadata)
      values(auth.uid(),'database_expansion_registered','managed_database',v_id,
        jsonb_build_object('project_ref',v_ref,'label',v_label,'routing_mode',v_mode));
  elsif p_action = 'routing' then
    v_id := (p_payload->>'id')::uuid;
    v_mode := p_payload->>'routing_mode';
    if v_mode not in ('manual','automatic') then
      raise exception 'Routing mode must be manual or automatic' using errcode='22023';
    end if;
    update studio_private.managed_databases
      set routing_mode=v_mode,updated_at=now()
      where id=v_id and status in ('ready','pending_provisioning','failed');
    if not found then raise exception 'Database not found or currently provisioning' using errcode='22023'; end if;
    insert into public.studio_audit_logs(actor_id,action,entity_type,entity_id,metadata)
      values(auth.uid(),'database_routing_mode_changed','managed_database',v_id,jsonb_build_object('routing_mode',v_mode));
  elsif p_action <> 'list' or p_action is null then
    raise exception 'Unsupported database expansion action' using errcode='22023';
  end if;

  return jsonb_build_object(
    'databases', coalesce((
      select jsonb_agg(jsonb_build_object(
        'id',id,'project_ref',project_ref,'label',label,'project_url',project_url,
        'routing_mode',routing_mode,'status',status,'capacity_bytes',capacity_bytes,
        'last_health_check_at',last_health_check_at,'created_at',created_at
      ) order by created_at desc)
      from studio_private.managed_databases
    ),'[]'::jsonb)
  );
end $$;

revoke all on function public.studio_database_expansion(text,jsonb) from public,anon,authenticated;
grant execute on function public.studio_database_expansion(text,jsonb) to authenticated;
