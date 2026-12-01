from __future__ import annotations

import io
import json
import sqlite3
import zipfile
from pathlib import Path

import pytest
import zstandard

from backend.app.apkg_parser import parse_apkg

FIXTURE = Path(__file__).resolve().parents[2] / "tests" / "fixtures" / "sample_deck.apkg"


def test_parses_fixture_cards_cloze_and_content_addressed_media() -> None:
    with parse_apkg(FIXTURE) as package:
        assert len(package.cards) == 4
        assert package.cards[0].note_guid == "guid_basic_1"
        assert package.cards[0].front.text == "Bonjour monde"
        assert "<script" not in package.cards[0].front.html
        assert "onclick" not in package.cards[0].front.html
        assert package.cards[0].front.media
        assert any(reference.endswith(".mp3") for reference in package.cards[0].back.media)
        cloze = [card for card in package.cards if card.card_type == "cloze"]
        assert [card.front.cloze["number"] for card in cloze] == [1, 2]
        assert [card.anki_note_guid for card in cloze] == ["guid_cloze_1#c1", "guid_cloze_1#c2"]
        assert len(package.media) == 2
        assert len({media.reference for media in package.media.values()}) == 2
        for media in package.media.values():
            assert media.path.is_file()
            assert media.path.name == media.reference


def test_handles_empty_package_and_malformed_archive(tmp_path: Path) -> None:
    empty = _make_package(tmp_path, notes=[])
    with parse_apkg(empty) as package:
        assert package.cards == []

    corrupt = tmp_path / "corrupt.apkg"
    corrupt.write_bytes(b"not a zip")
    with pytest.raises(ValueError, match="Invalid or unsupported"):
        parse_apkg(corrupt)


def test_sanitizes_malformed_html_and_resolves_unicode_and_duplicate_media(tmp_path: Path) -> None:
    archive_path = _make_package(
        tmp_path,
        notes=[(
            "note-é-東京",
            1,
            "étiquette spéciale",
            '<div><b onclick="alert(1)">été &amp; 東京<div>mal fermé</b>'
            '<img src="déjà-vu.png"><img src="déjà-vu-duplicate.png">'
            '<img src="missing.png"><a href="javascript:alert(1)">lien</a>'
            '<script>alert(2)</script>[sound:missing.mp3]</div>',
            "réponse ✓",
        )],
        media={"déjà-vu.png": b"same image", "déjà-vu-duplicate.png": b"same image"},
    )

    with parse_apkg(archive_path) as package:
        card = package.cards[0]
        assert card.note_guid == "note-é-東京"
        assert card.tags == ["étiquette", "spéciale"]
        assert "été & 東京" in card.front.text
        assert "mal fermé" in card.front.text
        assert "javascript:" not in card.front.html
        assert "onclick" not in card.front.html
        assert "<script" not in card.front.html
        assert "missing.png" not in card.front.html
        assert len(card.front.media) == 1
        assert len(package.media) == 1
        assert card.back.text == "réponse ✓"


def test_reads_zstd_compressed_collection_anki21b(tmp_path: Path) -> None:
    source = _make_package(tmp_path, notes=[("guid-zstd", 1, "", "質問", "答え")], compressed=True)
    with parse_apkg(source) as package:
        assert len(package.cards) == 1
        assert package.cards[0].front.text == "質問"


def _make_package(
    tmp_path: Path,
    notes: list[tuple[str, int, str, str, str]],
    media: dict[str, bytes] | None = None,
    compressed: bool = False,
) -> Path:
    db_path = tmp_path / "collection.sqlite"
    connection = sqlite3.connect(db_path)
    connection.executescript(
        "CREATE TABLE col (models TEXT);"
        "CREATE TABLE notes (id INTEGER PRIMARY KEY, guid TEXT, mid INTEGER, tags TEXT, flds TEXT);"
        "CREATE TABLE cards (nid INTEGER, ord INTEGER);"
    )
    connection.execute(
        "INSERT INTO col(models) VALUES (?)",
        (json.dumps({"1": {"name": "Basic", "type": 0}}),),
    )
    for index, (guid, note_id, tags, front, back) in enumerate(notes):
        connection.execute(
            "INSERT INTO notes(id,guid,mid,tags,flds) VALUES (?,?,?,?,?)",
            (note_id, guid, 1, f" {tags} ", f"{front}\x1f{back}"),
        )
        connection.execute("INSERT INTO cards(nid,ord) VALUES (?,0)", (note_id,))
    connection.commit()
    connection.close()
    collection_name = "collection.anki21b" if compressed else "collection.anki2"
    collection_data = db_path.read_bytes()
    if compressed:
        collection_data = zstandard.ZstdCompressor().compress(collection_data)
    package_path = tmp_path / "generated.apkg"
    media = media or {}
    with zipfile.ZipFile(package_path, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr(collection_name, collection_data)
        archive.writestr("media", json.dumps({str(i): name for i, name in enumerate(media)}, ensure_ascii=False))
        for index, content in enumerate(media.values()):
            archive.writestr(str(index), content)
    return package_path
