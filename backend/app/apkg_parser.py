"""Safe extraction and normalization of Anki ``.apkg`` archives."""

from __future__ import annotations

import hashlib
import html
import io
import json
import re
import shutil
import sqlite3
import tempfile
import unicodedata
import zipfile
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import unquote, urlsplit

import zstandard
from bs4 import BeautifulSoup

MAX_ARCHIVE_BYTES = 100 * 1024 * 1024
MAX_COLLECTION_BYTES = 300 * 1024 * 1024
MAX_MEDIA_BYTES = 100 * 1024 * 1024
MAX_UNCOMPRESSED_BYTES = 500 * 1024 * 1024

CLOZE = re.compile(r"\{\{c(\d+)::(.*?)(?:::(.*?))?}}", re.IGNORECASE | re.DOTALL)
SOUND = re.compile(r"\[sound:([^]]+)]", re.IGNORECASE)
UNSAFE_TAGS = {"script", "style", "iframe", "object", "embed", "form", "input", "button", "textarea", "select", "option"}
ALLOWED_TAGS = {
    "a", "b", "blockquote", "br", "caption", "code", "del", "div", "em", "h1", "h2", "h3",
    "hr", "i", "li", "ol", "p", "pre", "s", "span", "strong", "sub", "sup", "table", "tbody",
    "td", "th", "thead", "tr", "u", "ul", "anki-media",
}
ALLOWED_ATTRIBUTES = {
    "a": {"href", "title"},
    "anki-media": {"src", "kind"},
    "li": {"value"},
    "ol": {"start", "type"},
    "span": {"class", "lang", "dir", "title"},
    "div": {"class", "lang", "dir", "title"},
    "td": {"colspan", "rowspan"},
    "th": {"colspan", "rowspan"},
}


@dataclass(frozen=True)
class ExtractedMedia:
    original_name: str
    sha256: str
    extension: str
    path: Path

    @property
    def reference(self) -> str:
        return f"{self.sha256}.{self.extension}"


@dataclass(frozen=True)
class CardContent:
    text: str
    html: str
    media: list[str]
    cloze: dict[str, object] | None = None

    def as_json(self) -> dict[str, object]:
        result: dict[str, object] = {"text": self.text, "html": self.html, "media": self.media}
        if self.cloze:
            result["cloze"] = self.cloze
        return result


@dataclass(frozen=True)
class ParsedCard:
    note_guid: str
    card_type: str
    front: CardContent
    back: CardContent
    tags: list[str]

    @property
    def anki_note_guid(self) -> str:
        if self.card_type == "cloze":
            number = (self.front.cloze or {}).get("number", 1)
            return f"{self.note_guid}#c{number}"
        return self.note_guid


class ParsedApkg:
    """Parsed cards and media, owning a temporary directory until closed."""

    def __init__(self, cards: list[ParsedCard], media: dict[str, ExtractedMedia], temp_dir: Path):
        self.cards = cards
        self.media = media
        self._temp_dir = temp_dir

    def close(self) -> None:
        shutil.rmtree(self._temp_dir, ignore_errors=True)

    def __enter__(self) -> ParsedApkg:
        return self

    def __exit__(self, *_: object) -> None:
        self.close()


def parse_apkg(source: Path) -> ParsedApkg:
    """Parse an Anki archive without extracting untrusted ZIP paths to disk."""
    source = Path(source)
    if not source.is_file():
        raise ValueError("Anki package does not exist")
    if source.stat().st_size > MAX_ARCHIVE_BYTES:
        raise ValueError("Anki package exceeds the 100 MiB upload limit")

    temp_dir = Path(tempfile.mkdtemp(prefix="anki-apkg-"))
    try:
        with zipfile.ZipFile(source) as archive:
            infos = archive.infolist()
            if sum(item.file_size for item in infos) > MAX_UNCOMPRESSED_BYTES:
                raise ValueError("Anki package expands beyond the 500 MiB safety limit")
            collection_info = next(
                (archive.getinfo(name) for name in ("collection.anki2", "collection.anki21b") if name in archive.namelist()),
                None,
            )
            if collection_info is None:
                raise ValueError("Archive contains neither collection.anki2 nor collection.anki21b")
            if collection_info.file_size > MAX_COLLECTION_BYTES:
                raise ValueError("Anki collection exceeds the 300 MiB safety limit")

            collection_path = temp_dir / "collection.sqlite"
            raw_collection = archive.read(collection_info)
            if collection_info.filename.endswith(".anki21b"):
                _decompress_collection(raw_collection, collection_path)
            else:
                collection_path.write_bytes(raw_collection)

            media_by_name = _extract_media(archive, temp_dir)
            cards = _read_cards(collection_path, media_by_name)
            media_by_reference = {media.reference: media for media in media_by_name.values()}
            return ParsedApkg(cards, media_by_reference, temp_dir)
    except (zipfile.BadZipFile, zstandard.ZstdError, sqlite3.Error, json.JSONDecodeError) as exc:
        shutil.rmtree(temp_dir, ignore_errors=True)
        raise ValueError("Invalid or unsupported Anki package") from exc
    except Exception:
        shutil.rmtree(temp_dir, ignore_errors=True)
        raise


def _decompress_collection(compressed: bytes, target: Path) -> None:
    total = 0
    with zstandard.ZstdDecompressor().stream_reader(io.BytesIO(compressed)) as reader, target.open("wb") as output:
        while chunk := reader.read(64 * 1024):
            total += len(chunk)
            if total > MAX_COLLECTION_BYTES:
                raise ValueError("Compressed Anki collection expands beyond the 300 MiB safety limit")
            output.write(chunk)


def _extract_media(archive: zipfile.ZipFile, temp_dir: Path) -> dict[str, ExtractedMedia]:
    try:
        manifest = json.loads(archive.read("media").decode("utf-8"))
    except KeyError:
        return {}
    if not isinstance(manifest, dict):
        raise ValueError("Invalid Anki media manifest")

    by_name: dict[str, ExtractedMedia] = {}
    by_reference: dict[str, ExtractedMedia] = {}
    total = 0
    for number, untrusted_name in sorted(manifest.items(), key=lambda item: int(item[0]) if str(item[0]).isdigit() else 2**63):
        if not isinstance(untrusted_name, str):
            continue
        name = _basename(untrusted_name)
        try:
            info = archive.getinfo(str(number))
        except KeyError:
            continue
        if info.file_size > MAX_MEDIA_BYTES:
            raise ValueError(f"Anki media file exceeds the 100 MiB safety limit: {name}")
        total += info.file_size
        if total > MAX_UNCOMPRESSED_BYTES:
            raise ValueError("Anki media exceeds the 500 MiB safety limit")
        content = archive.read(info)
        digest = hashlib.sha256(content).hexdigest()
        extension = _safe_extension(name)
        reference = f"{digest}.{extension}"
        media = by_reference.get(reference)
        if media is None:
            path = temp_dir / "media" / reference
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
            media = ExtractedMedia(name, digest, extension, path)
            by_reference[reference] = media
        by_name[name] = media
        by_name[name.casefold()] = media
    return by_name


def _read_cards(collection_path: Path, media_by_name: dict[str, ExtractedMedia]) -> list[ParsedCard]:
    connection = sqlite3.connect(f"file:{collection_path.as_posix()}?mode=ro", uri=True)
    try:
        tables = {row[0] for row in connection.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        if "notes" not in tables or "cards" not in tables:
            raise ValueError("Anki collection is missing notes or cards tables")
        models: dict[int, dict[str, object]] = {}
        if "col" in tables:
            columns = {row[1] for row in connection.execute("PRAGMA table_info(col)")}
            model_column = next((name for name in ("models", "notetypes") if name in columns), None)
            if model_column:
                row = connection.execute(f"SELECT {model_column} FROM col LIMIT 1").fetchone()
                if row and row[0]:
                    raw_models = json.loads(row[0])
                    if isinstance(raw_models, dict):
                        for key, value in raw_models.items():
                            if str(key).isdigit() and isinstance(value, dict):
                                models[int(key)] = value

        cards_by_note: dict[int, list[int]] = {}
        for note_id, ordinal in connection.execute("SELECT nid, ord FROM cards ORDER BY nid, ord"):
            cards_by_note.setdefault(int(note_id), []).append(int(ordinal))

        parsed: list[ParsedCard] = []
        for note_id, guid, model_id, raw_tags, raw_fields in connection.execute(
            "SELECT id, guid, mid, tags, flds FROM notes ORDER BY id"
        ):
            fields = str(raw_fields or "").split("\x1f")
            model = models.get(int(model_id), {})
            is_cloze = model.get("type") == 1 or "cloze" in str(model.get("name", "")).casefold() or any(CLOZE.search(field) for field in fields)
            tags = list(dict.fromkeys(str(raw_tags or "").split()))
            ordinals = set(cards_by_note.get(int(note_id), []))
            if is_cloze:
                parsed.extend(_cloze_cards(str(guid), fields, tags, ordinals, media_by_name))
            else:
                front = _normalize_html(fields[0] if fields else "", media_by_name)
                back = _normalize_html("<br>".join(fields[1:]), media_by_name)
                parsed.append(ParsedCard(str(guid), "basic", front, back, tags))
        return parsed
    finally:
        connection.close()


def _cloze_cards(
    guid: str,
    fields: list[str],
    tags: list[str],
    ordinals: set[int],
    media_by_name: dict[str, ExtractedMedia],
) -> list[ParsedCard]:
    source = fields[0] if fields else ""
    matches = list(CLOZE.finditer(source))
    grouped: dict[int, list[re.Match[str]]] = {}
    for match in matches:
        grouped.setdefault(int(match.group(1)), []).append(match)
    numbers = sorted(grouped)
    selected = numbers if not ordinals else [number for index, number in enumerate(numbers) if index in ordinals]
    extra = "<br>".join(fields[1:])
    result: list[ParsedCard] = []
    for number in selected:
        selected_match = grouped[number][0]
        answer = selected_match.group(2)
        hint = selected_match.group(3) or None

        def replace_cloze(match: re.Match[str]) -> str:
            if int(match.group(1)) == number:
                return '<span class="cloze">[...]</span>'
            return match.group(2)

        prompt = CLOZE.sub(replace_cloze, source)
        front = _normalize_html(prompt, media_by_name)
        front = CardContent(
            front.text,
            front.html,
            front.media,
            {"number": number, "answer": _plain_text(answer), **({"hint": _plain_text(hint)} if hint else {})},
        )
        back = _normalize_html(f'<div class="cloze-answer">{answer}</div>' + (f"<br>{extra}" if extra else ""), media_by_name)
        result.append(ParsedCard(guid, "cloze", front, back, tags))
    return result


def _normalize_html(source: str, media_by_name: dict[str, ExtractedMedia]) -> CardContent:
    media_refs: list[str] = []

    def resolve(name: str) -> ExtractedMedia | None:
        normalized = _basename(unquote(name.strip()))
        return media_by_name.get(normalized) or media_by_name.get(normalized.casefold())

    def replace_sound(match: re.Match[str]) -> str:
        media = resolve(match.group(1))
        if media is None:
            return ""
        media_refs.append(media.reference)
        return f'<anki-media src="{html.escape(media.reference, quote=True)}" kind="audio"></anki-media>'

    soup = BeautifulSoup(source, "html.parser")
    for element in soup.find_all(list(UNSAFE_TAGS) + ["anki-media"]):
        element.decompose()
    safe_source = soup.body.decode_contents() if soup.body else soup.decode_contents()
    soup = BeautifulSoup(SOUND.sub(replace_sound, safe_source), "html.parser")
    for element in soup.find_all(list(UNSAFE_TAGS)):
        element.decompose()
    for image in list(soup.find_all("img")):
        media = resolve(str(image.get("src", "")))
        if media is None:
            image.decompose()
            continue
        replacement = soup.new_tag("anki-media", src=media.reference, kind="image")
        image.replace_with(replacement)
        media_refs.append(media.reference)

    for tag in list(soup.find_all(True)):
        if tag.name not in ALLOWED_TAGS:
            tag.unwrap()
            continue
        allowed = ALLOWED_ATTRIBUTES.get(tag.name, set())
        for attribute in list(tag.attrs):
            if attribute not in allowed:
                del tag.attrs[attribute]
        if tag.name == "a" and "href" in tag.attrs:
            href = str(tag.attrs["href"]).strip()
            scheme = urlsplit(href).scheme.casefold()
            if scheme and scheme not in {"http", "https", "mailto"}:
                del tag.attrs["href"]

    body = soup.body.decode_contents() if soup.body else soup.decode_contents()
    body = body.replace("\r\n", "\n").replace("\r", "\n")
    body = re.sub(r"[\t \u00a0]+", " ", body)
    text = _plain_text(body)
    safe_media = list(dict.fromkeys(media_refs))
    return CardContent(text, body, safe_media)


def _plain_text(value: str | None) -> str:
    if not value:
        return ""
    soup = BeautifulSoup(value, "html.parser")
    for br in soup.find_all("br"):
        br.replace_with("\n")
    text = soup.get_text("", strip=False).replace("\xa0", " ")
    text = re.sub(r"[\t ]+", " ", text)
    return re.sub(r" *\n *", "\n", text).strip()


def _basename(name: str) -> str:
    normalized = unicodedata.normalize("NFC", name.replace("\\", "/"))
    return normalized.rsplit("/", 1)[-1]


def _safe_extension(name: str) -> str:
    extension = _basename(name).rsplit(".", 1)[-1].lower() if "." in _basename(name) else "bin"
    return extension if re.fullmatch(r"[a-z0-9]{1,10}", extension) else "bin"
