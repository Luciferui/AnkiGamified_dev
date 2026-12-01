"""Supabase Storage and PostgreSQL operations for Anki package imports."""

from __future__ import annotations

import mimetypes
from urllib.parse import quote

import httpx
from fastapi import HTTPException
from psycopg.types.json import Jsonb

from backend.app.apkg_parser import ExtractedMedia, ParsedCard
from backend.app.db import get_db_connection


async def upload_media(
    client: httpx.AsyncClient, supabase_url: str, service_role_key: str, media: ExtractedMedia
) -> int:
    """Upload a content-addressed object once; return 1 only when it was uploaded."""
    object_url = f"{supabase_url.rstrip('/')}/storage/v1/object/card-media/{quote(media.reference, safe='.')}"
    headers = {
        "apikey": service_role_key,
        "Authorization": f"Bearer {service_role_key}",
    }
    try:
        existing = await client.head(object_url, headers=headers)
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Supabase Storage could not check an imported media file") from exc
    if existing.is_success:
        return 0
    if existing.status_code != 404:
        raise HTTPException(status_code=502, detail="Supabase Storage could not check an imported media file")

    content_type = mimetypes.guess_type(f"media.{media.extension}")[0] or "application/octet-stream"
    try:
        response = await client.post(
            object_url,
            headers={**headers, "Content-Type": content_type, "x-upsert": "true"},
            content=media.path.read_bytes(),
        )
    except httpx.HTTPError as exc:
        raise HTTPException(status_code=502, detail="Supabase Storage could not save an imported media file") from exc
    if response.is_success:
        return 1
    # A concurrent importer may have uploaded this content-addressed object after HEAD.
    if response.status_code in {400, 409}:
        try:
            existing = await client.head(object_url, headers=headers)
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail="Supabase Storage could not check an imported media file") from exc
        if existing.is_success:
            return 0
    raise HTTPException(status_code=502, detail="Supabase Storage could not save an imported media file")


def upsert_cards(deck_id: str, user_id: str, cards: list[ParsedCard]) -> tuple[int, int]:
    """Idempotently upsert imported cards, leaving unchanged rows untouched."""
    if not cards:
        return 0, 0
    inserted = 0
    updated = 0
    statement = """
        INSERT INTO public.cards (
            deck_id, author_id, anki_note_guid, card_type, front_json, back_json, tags
        )
        VALUES (%s, %s, %s, %s, %s, %s, %s)
        ON CONFLICT (deck_id, anki_note_guid) DO UPDATE SET
            card_type = EXCLUDED.card_type,
            front_json = EXCLUDED.front_json,
            back_json = EXCLUDED.back_json,
            tags = EXCLUDED.tags,
            version = public.cards.version + 1,
            updated_at = NOW()
        WHERE (public.cards.card_type, public.cards.front_json, public.cards.back_json, public.cards.tags)
            IS DISTINCT FROM (EXCLUDED.card_type, EXCLUDED.front_json, EXCLUDED.back_json, EXCLUDED.tags)
        RETURNING (xmax = 0)
    """
    with get_db_connection() as connection:
        with connection.cursor() as cursor:
            for card in cards:
                cursor.execute(
                    statement,
                    (
                        deck_id,
                        user_id,
                        card.anki_note_guid,
                        card.card_type,
                        Jsonb(card.front.as_json()),
                        Jsonb(card.back.as_json()),
                        card.tags,
                    ),
                )
                result = cursor.fetchone()
                if result is None:
                    continue
                if bool(result[0]):
                    inserted += 1
                else:
                    updated += 1
    return inserted, updated
