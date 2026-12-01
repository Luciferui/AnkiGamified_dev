"""FastAPI endpoints for AnkiGamified backend operations."""

from __future__ import annotations

import os
import tempfile
from pathlib import Path
from uuid import UUID

import httpx
import psycopg
from dotenv import load_dotenv
from fastapi import FastAPI, File, Header, HTTPException, UploadFile
from fastapi.concurrency import run_in_threadpool
from pydantic import BaseModel

from backend.app.apkg_parser import parse_apkg
from backend.app.db import REPO_ROOT, get_db_connection
from backend.app.importer import upload_media as _upload_media, upsert_cards as _upsert_cards

load_dotenv(REPO_ROOT / ".env")

MAX_UPLOAD_BYTES = 100 * 1024 * 1024
app = FastAPI(title="AnkiGamified API", version="1.0.0")


class ImportResult(BaseModel):
    deck_id: str
    cards_imported: int
    cards_updated: int
    media_uploaded: int


@app.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok"}


@app.post("/api/v1/decks/{deck_id}/import-apkg", response_model=ImportResult)
async def import_apkg(
    deck_id: UUID,
    file: UploadFile = File(...),
    authorization: str | None = Header(default=None),
) -> ImportResult:
    """Import cards for a verified Supabase deck editor or owner."""
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="A Supabase access token is required")
    if not file.filename or not file.filename.lower().endswith(".apkg"):
        raise HTTPException(status_code=400, detail="Select an .apkg file")

    settings = _supabase_settings()
    if not settings[0] or not settings[1] or not settings[2] or not os.environ.get("DATABASE_URL"):
        raise HTTPException(status_code=503, detail="Supabase import is not configured")
    supabase_url, anon_key, service_role_key = settings
    access_token = authorization.removeprefix("Bearer ").strip()
    if not access_token:
        raise HTTPException(status_code=401, detail="A Supabase access token is required")

    deck_key = str(deck_id)
    async with httpx.AsyncClient(timeout=httpx.Timeout(30.0, connect=10.0)) as client:
        user_id = await _verify_supabase_user(client, supabase_url, anon_key, access_token)
        try:
            role = await run_in_threadpool(_deck_role, deck_key, user_id)
        except psycopg.Error as exc:
            raise HTTPException(status_code=503, detail="The database could not verify deck access") from exc
        if role not in {"owner", "editor"}:
            raise HTTPException(status_code=403, detail="Only deck owners and editors can import cards")

        payload = await file.read(MAX_UPLOAD_BYTES + 1)
        await file.close()
        if len(payload) > MAX_UPLOAD_BYTES:
            raise HTTPException(status_code=413, detail="Anki package exceeds the 100 MiB upload limit")

        with tempfile.NamedTemporaryFile(prefix="ankigamified-", suffix=".apkg", delete=False) as upload:
            upload.write(payload)
            upload_path = Path(upload.name)
        try:
            parsed = await run_in_threadpool(parse_apkg, upload_path)
            with parsed:
                media_uploaded = 0
                referenced = {ref for card in parsed.cards for ref in card.front.media + card.back.media}
                for reference in sorted(referenced):
                    media = parsed.media.get(reference)
                    if media is None:
                        continue
                    media_uploaded += await _upload_media(
                        client, supabase_url, service_role_key, media
                    )
                imported, updated = await run_in_threadpool(_upsert_cards, deck_key, user_id, parsed.cards)
                return ImportResult(
                    deck_id=deck_key,
                    cards_imported=imported,
                    cards_updated=updated,
                    media_uploaded=media_uploaded,
                )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        except psycopg.Error as exc:
            raise HTTPException(status_code=502, detail="The database could not save the imported cards") from exc
        finally:
            upload_path.unlink(missing_ok=True)


def _supabase_settings() -> tuple[str | None, str | None, str | None]:
    load_dotenv(REPO_ROOT / ".env")
    return (
        os.environ.get("SUPABASE_URL"),
        os.environ.get("SUPABASE_ANON_KEY"),
        os.environ.get("SUPABASE_SERVICE_ROLE_KEY"),
    )


async def _verify_supabase_user(
    client: httpx.AsyncClient, supabase_url: str, anon_key: str, access_token: str
) -> str:
    try:
        response = await client.get(
            f"{supabase_url.rstrip('/')}/auth/v1/user",
            headers={"apikey": anon_key, "Authorization": f"Bearer {access_token}"},
        )
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Supabase authentication is temporarily unavailable") from exc
    if response.status_code in {401, 403}:
        raise HTTPException(status_code=401, detail="The Supabase access token is invalid or expired")
    if not response.is_success:
        raise HTTPException(status_code=502, detail="Supabase authentication is temporarily unavailable")
    try:
        user_id = response.json().get("id")
    except (ValueError, AttributeError) as exc:
        raise HTTPException(status_code=502, detail="Supabase returned an invalid user response") from exc
    if not user_id:
        raise HTTPException(status_code=401, detail="The Supabase access token has no user")
    return str(user_id)


def _deck_role(deck_id: str, user_id: str) -> str | None:
    with get_db_connection() as connection:
        with connection.cursor() as cursor:
            cursor.execute(
                "SELECT role FROM public.deck_members WHERE deck_id = %s AND user_id = %s",
                (deck_id, user_id),
            )
            row = cursor.fetchone()
            return row[0] if row else None
