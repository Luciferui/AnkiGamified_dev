from __future__ import annotations

import asyncio
import io
from pathlib import Path

import httpx
import pytest
from fastapi import HTTPException, UploadFile

from backend.app import main
from backend.app.apkg_parser import ExtractedMedia


def test_import_endpoint_authorizes_editor_and_upserts_cards(monkeypatch: pytest.MonkeyPatch) -> None:
    fixture = Path(__file__).resolve().parents[2] / "tests" / "fixtures" / "sample_deck.apkg"
    uploaded_media: list[str] = []
    saved_cards: list[int] = []

    monkeypatch.setattr(main, "_supabase_settings", lambda: ("https://example.test", "anon", "service"))
    monkeypatch.setenv("DATABASE_URL", "postgresql://unit-test")
    async def verify(*_args: object) -> str:
        return "user-1"

    async def upload(_client: object, _url: str, _key: str, media: ExtractedMedia) -> int:
        uploaded_media.append(media.reference)
        return 1

    def upsert(_deck_id: str, _user_id: str, cards: list[object]) -> tuple[int, int]:
        saved_cards.append(len(cards))
        return len(cards), 0

    monkeypatch.setattr(main, "_verify_supabase_user", verify)
    monkeypatch.setattr(main, "_deck_role", lambda _deck, _user: "editor")
    monkeypatch.setattr(main, "_upload_media", upload)
    monkeypatch.setattr(main, "_upsert_cards", upsert)

    async def invoke() -> main.ImportResult:
        return await main.import_apkg(
            "deck-1",
            UploadFile(filename="sample.apkg", file=io.BytesIO(fixture.read_bytes())),
            "Bearer test-token",
        )

    result = asyncio.run(invoke())
    assert result.deck_id == "deck-1"
    assert result.cards_imported == 4
    assert result.cards_updated == 0
    assert result.media_uploaded == 2
    assert len(uploaded_media) == 2
    assert saved_cards == [4]


def test_import_endpoint_rejects_non_editors(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(main, "_supabase_settings", lambda: ("https://example.test", "anon", "service"))
    monkeypatch.setenv("DATABASE_URL", "postgresql://unit-test")

    async def verify(*_args: object) -> str:
        return "user-1"

    monkeypatch.setattr(main, "_verify_supabase_user", verify)
    monkeypatch.setattr(main, "_deck_role", lambda _deck, _user: "member")

    async def invoke() -> None:
        await main.import_apkg(
            "deck-1",
            UploadFile(filename="empty.apkg", file=io.BytesIO(b"invalid")),
            "Bearer test-token",
        )

    with pytest.raises(HTTPException) as error:
        asyncio.run(invoke())
    assert error.value.status_code == 403


def test_existing_content_addressed_media_is_not_uploaded_twice(tmp_path: Path) -> None:
    media_path = tmp_path / "sha256.png"
    media_path.write_bytes(b"the same bytes")
    media = ExtractedMedia("image.png", "sha256", "png", media_path)
    requests: list[str] = []

    async def invoke() -> int:
        async def handler(request: httpx.Request) -> httpx.Response:
            requests.append(request.method)
            assert request.url.path.endswith("/card-media/sha256.png")
            return httpx.Response(200 if request.method == "HEAD" else 500)

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            return await main._upload_media(client, "https://example.test", "service", media)

    assert asyncio.run(invoke()) == 0
    assert requests == ["HEAD"]
