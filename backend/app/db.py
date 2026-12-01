"""Database connection and SQL migration utilities for the AnkiGamified backend."""

from __future__ import annotations

import os
import re
import urllib.parse
from pathlib import Path

import psycopg
from dotenv import load_dotenv

REPO_ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS_DIR = Path(__file__).resolve().parents[1] / "supabase" / "migrations"

_POOLER_REGIONS = (
    "aws-1-eu-west-1",
    "aws-0-eu-west-1",
    "aws-0-eu-west-3",
    "aws-0-eu-central-1",
    "aws-1-eu-central-1",
    "aws-0-us-east-1",
)


def _load_env() -> None:
    env_path = REPO_ROOT / ".env"
    if env_path.exists():
        load_dotenv(env_path)


def _connect_pooler_fallback(database_url: str, original_err: Exception) -> psycopg.Connection:
    """Fall back to the Supabase IPv4 session pooler when direct IPv6 DNS fails."""
    parsed = urllib.parse.urlparse(database_url)
    host = parsed.hostname or ""
    match = re.match(r"^db\.([a-z0-9]+)\.supabase\.co$", host)
    if not match:
        raise original_err

    project_ref = match.group(1)
    password = urllib.parse.unquote(parsed.password or os.environ.get("PROJECT_PASSWORD", ""))
    dbname = (parsed.path or "/postgres").lstrip("/") or "postgres"

    custom_host = os.environ.get("SUPABASE_POOLER_HOST")
    candidate_hosts = [custom_host] if custom_host else [f"{r}.pooler.supabase.com" for r in _POOLER_REGIONS]

    last_err: Exception = original_err
    for pooler_host in candidate_hosts:
        try:
            return psycopg.connect(
                host=pooler_host,
                port=5432,
                dbname=dbname,
                user=f"postgres.{project_ref}",
                password=password,
                sslmode="require",
                connect_timeout=10,
            )
        except psycopg.OperationalError as exc:
            last_err = exc
    raise last_err


def get_db_connection() -> psycopg.Connection:
    """Open a PostgreSQL connection using DATABASE_URL from .env."""
    _load_env()
    database_url = os.environ.get("DATABASE_URL")
    if not database_url:
        raise RuntimeError("DATABASE_URL is not set in environment or .env")

    try:
        return psycopg.connect(database_url, connect_timeout=10)
    except psycopg.OperationalError as exc:
        return _connect_pooler_fallback(database_url, exc)


def apply_migrations(conn: psycopg.Connection, migrations_dir: Path = MIGRATIONS_DIR) -> list[str]:
    """Execute ordered SQL migration files from migrations_dir."""
    sql_files = sorted(migrations_dir.glob("*.sql"))
    if not sql_files:
        raise FileNotFoundError(f"No migration files found in {migrations_dir}")

    applied: list[str] = []
    with conn.cursor() as cur:
        for sql_file in sql_files:
            sql = sql_file.read_text(encoding="utf-8")
            cur.execute(sql)
            applied.append(sql_file.name)
    conn.commit()
    return applied
