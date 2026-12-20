#!/usr/bin/env python3
"""Trusted, non-client runner for Studio backup requests. Never restores or switches databases."""
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.parse import urlparse, unquote, parse_qs

PRIMARY = "ucmjkynbsuwvaqtfzrcq"
REF = re.compile(r"^[a-z0-9]{20}$")
UUID = re.compile(r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")

def validate_ref(ref):
    if not REF.fullmatch(ref) or ref == PRIMARY:
        raise ValueError("Destination must be a different Supabase project")
    return ref

def validate_dsn(dsn):
    u = urlparse(dsn)
    params = parse_qs(u.query)
    # Disallow libpq connection-string overrides (including host/user/dbname).
    if set(params) - {"sslmode"} or params.get("sslmode") != ["verify-full"]:
        raise ValueError("Source DSN must use sslmode=verify-full with no connection overrides")
    host = u.hostname or ""
    user = unquote(u.username or "")
    expected_direct = host == "db."+PRIMARY+".supabase.co" and user == "postgres"
    expected_pooler = host.endswith(".pooler.supabase.com") and user == "postgres."+PRIMARY
    if u.scheme not in ("postgres", "postgresql") or not (expected_direct or expected_pooler) or u.port != 5432 or u.path != "/postgres":
        raise ValueError("Source DSN must address the expected OAFLIX project and session port")
    return dsn

def required(key):
    v = os.environ.get(key, "")
    if not v:
        raise ValueError("Missing configuration: "+key)
    return v

def run(args, env, stdin=None, timeout=21600):
    # Command output might contain secrets or filenames; do not export it to logs.
    p = subprocess.run(args, env=env, input=stdin, text=True, capture_output=True, timeout=timeout)
    if p.returncode:
        raise RuntimeError(args[0]+" operation failed (exit "+str(p.returncode)+")")
    return p.stdout.strip()

def sql(query, env, **values):
    args = ["psql","-X","-qAt","-v","ON_ERROR_STOP=1"]
    for key, value in values.items():
        args += ["-v", key+"="+value]
    return run(args,env,stdin=query,timeout=60)

def rclone_env(target, source_region, target_region):
    # Separate credential pairs. Fixed HTTPS endpoints prevent arbitrary client supplied destinations.
    e = {k:v for k,v in os.environ.items() if not k.startswith(("RCLONE_", "AWS_","OAFLIX_","PG"))}
    # Use explicit config rather than any machine-wide rclone configuration.
    for remote,ref,region,prefix in (("SOURCE",PRIMARY,source_region,"SOURCE"),("DEST",target,target_region,"DEST")):
        p="RCLONE_CONFIG_"+remote+"_"
        e.update({p+"TYPE":"s3",p+"PROVIDER":"Other",p+"ENDPOINT":"https://"+ref+".storage.supabase.co/storage/v1/s3",
                  p+"REGION":region,p+"ACCESS_KEY_ID":required("OAFLIX_"+prefix+"_S3_KEY"),p+"SECRET_ACCESS_KEY":required("OAFLIX_"+prefix+"_S3_SECRET"),
                  p+"FORCE_PATH_STYLE":"true",p+"NO_CHECK_BUCKET":"true"})
    e.update({"RCLONE_CONFIG_BACKUP_TYPE":"crypt","RCLONE_CONFIG_BACKUP_REMOTE":"dest:oaflix-backups",
              "RCLONE_CONFIG_BACKUP_PASSWORD":required("OAFLIX_RCLONE_CRYPT_PASSWORD"),
              "RCLONE_CONFIG_BACKUP_PASSWORD2":required("OAFLIX_RCLONE_CRYPT_SALT"),
              "RCLONE_CONFIG_BACKUP_FILENAME_ENCRYPTION":"standard","RCLONE_CONFIG_BACKUP_DIRECTORY_NAME_ENCRYPTION":"true"})
    return e

def sha256(path):
    h=hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda:f.read(1024*1024),b""): h.update(block)
    return h.hexdigest()

def main():
    os.umask(0o077)
    target=validate_ref(required("OAFLIX_BACKUP_PROJECT_REF"))
    dsn=validate_dsn(required("OAFLIX_SOURCE_DB_URL"))
    # CLI's split database dump plus media transfer needs a quiescent project
    # for a recovery-consistent snapshot. Operator/orchestrator owns the window.
    if required("OAFLIX_MAINTENANCE_CONFIRMED") != "yes":
        raise ValueError("Confirm a quiescent maintenance window before running")
    for command in ("psql","supabase","rclone"):
        if not shutil.which(command): raise ValueError("Install "+command+" on the trusted runner")
    env = {k:v for k,v in os.environ.items() if not k.startswith(("PG","OAFLIX_","AWS_","RCLONE_"))}
    env["PGDATABASE"]=dsn
    env["PGSSLROOTCERT"]=required("OAFLIX_PG_SSL_ROOT_CERT")
    remote_env=rclone_env(target,required("OAFLIX_SOURCE_REGION"),required("OAFLIX_DEST_REGION"))
    # Daily scheduling is opt-in for a registered, explicitly configured destination.
    # No registered target ever becomes a network destination by itself.
    job=sql("""
        update studio_private.database_backup_runs set status='failed',finished_at=now()
          where project_ref=:'ref' and status='running' and started_at < now()-interval '48 hours';
        insert into studio_private.database_backup_runs(project_ref)
          select project_ref from studio_private.database_backup_targets t
          where project_ref=:'ref' and schedule='daily'
          and not exists(select 1 from studio_private.database_backup_runs r where r.project_ref=t.project_ref and r.requested_at>now()-interval '24 hours')
          on conflict(project_ref) where status in ('requested','running') do nothing;
        with next as (select id from studio_private.database_backup_runs where project_ref=:'ref'
          and status='requested' order by requested_at for update skip locked limit 1)
        update studio_private.database_backup_runs r set status='running',started_at=now()
          from next where r.id=next.id returning r.id;
    """,env,ref=target)
    if not job:
        print("No requested backup for this configured destination.");return
    if not UUID.fullmatch(job):
        raise RuntimeError("Unexpected job identifier")
    try:
        with tempfile.TemporaryDirectory(prefix="oaflix-backup-") as work:
            root=Path(work); db=root/"database";db.mkdir()
            # Supabase's documented roles, schema and data backup workflow.
            for name, flags in (("roles.sql",["--role-only"]),("schema.sql",[]),("data.sql",["--use-copy","--data-only","-x","storage.buckets_vectors","-x","storage.vector_indexes"])):
                f=db/name
                run(["supabase","db","dump","--db-url",dsn,"-f",str(f),*flags],env)
                if not f.is_file() or f.stat().st_size==0: raise RuntimeError("Missing database dump")
            bucket_rows=json.loads(sql("select coalesce(jsonb_agg(jsonb_build_object('id',id,'public',public) order by id),'[]') from storage.buckets;",env))
            manifest={"source_project":PRIMARY,"destination_project":target,"run":job,"created_utc":dt.datetime.now(dt.timezone.utc).isoformat(),
                      "database_files":{f.name:{"bytes":f.stat().st_size,"sha256":sha256(f)} for f in sorted(db.iterdir())},
                      "buckets":[],"scope":"database SQL, Supabase Storage objects and bucket visibility; external auth/function settings require separate recovery"}
            # An empty config path prevents accidental use of other remotes. All access is from explicit env.
            conf=root/"rclone.conf";conf.touch(mode=0o600)
            def rc(*args): return run(["rclone","--config",str(conf),"--log-level","ERROR",*args],remote_env)
            for row in bucket_rows:
                bucket=row["id"]
                if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,99}",bucket): raise RuntimeError("Unsupported bucket identifier")
                source="source:"+bucket
                destination="backup:"+job+"/media/"+bucket
                rc("copy",source,destination)
                # Download comparison verifies plaintext through the encrypted remote.
                rc("check",source,destination,"--download")
                size=json.loads(rc("size",source,"--json"))
                manifest["buckets"].append({"id":bucket,"public":row["public"],"count":size["count"],"bytes":size["bytes"]})
            mf=db/"manifest.json"
            mf.write_text(json.dumps(manifest,sort_keys=True,indent=2),encoding="utf-8")
            digest=sha256(mf)
            rc("copy",str(db),"backup:"+job+"/database")
            rc("check",str(db),"backup:"+job+"/database","--download")
            updated=sql("update studio_private.database_backup_runs set status='snapshot_verified',finished_at=now(),manifest_sha256=:'digest' where id=:'job'::uuid and status='running' returning id;",env,job=job,digest=digest)
            if updated!=job: raise RuntimeError("Backup status could not be confirmed")
        print("Encrypted snapshot transfer verified. A recovery drill is still required.")
    except BaseException:
        try:
            sql("update studio_private.database_backup_runs set status='failed',finished_at=now() where id=:'job'::uuid and status='running';",env,job=job)
        except Exception: pass
        raise RuntimeError("Backup failed; inspect the trusted runner environment without exposing credentials") from None

if __name__=="__main__":
    try: main()
    except (RuntimeError,ValueError) as exc:
        raise SystemExit(str(exc)) from None
