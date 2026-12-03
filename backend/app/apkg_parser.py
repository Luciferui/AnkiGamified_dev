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
from dataclasses import dataclass, field
from pathlib import Path
from urllib.parse import unquote, urlsplit

import zstandard
from bs4 import BeautifulSoup, Tag

MAX_ARCHIVE_BYTES = 100 * 1024 * 1024
MAX_COLLECTION_BYTES = 300 * 1024 * 1024
MAX_MEDIA_BYTES = 100 * 1024 * 1024
MAX_UNCOMPRESSED_BYTES = 500 * 1024 * 1024

ZSTD_MAGIC = b"\x28\xb5\x2f\xfd"
CLOZE = re.compile(r"\{\{c(\d+)::(.*?)(?:::(.*?))?}}", re.IGNORECASE | re.DOTALL)
SOUND = re.compile(r"\[sound:([^]]+)]", re.IGNORECASE)
FURIGANA = re.compile(r"([^\s>\[]+)\[([^]]+)]")
KANJI = re.compile(r"\[([^]]+)]")
CSS_URL = re.compile(r"url\(\s*(['\"]?)([^'\")]+)\1\s*\)", re.IGNORECASE)
UNSAFE_TAGS = {"script", "iframe", "object", "embed", "form", "noscript", "base", "meta"}
SAFE_SCHEMES = {"http", "https", "mailto"}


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
    type_answer: str | None = None
    css: str | None = None

    def as_json(self) -> dict[str, object]:
        result: dict[str, object] = {"text": self.text, "html": self.html, "media": self.media}
        if self.cloze:
            result["cloze"] = self.cloze
        if self.type_answer is not None:
            result["type_answer"] = self.type_answer
        if self.css:
            result["css"] = self.css
        return result


@dataclass(frozen=True)
class ParsedCard:
    note_guid: str
    card_type: str
    front: CardContent
    back: CardContent
    tags: list[str]
    card_ordinal: int = 0

    @property
    def anki_note_guid(self) -> str:
        if self.card_type == "cloze":
            number = (self.front.cloze or {}).get("number", 1)
            return f"{self.note_guid}#c{number}"
        if self.card_ordinal > 0:
            return f"{self.note_guid}#card{self.card_ordinal + 1}"
        return self.note_guid


@dataclass(frozen=True)
class _CardTemplate:
    ordinal: int
    name: str
    question_format: str
    answer_format: str


@dataclass(frozen=True)
class _Model:
    name: str
    cloze: bool
    css: str
    fields: list[str] = field(default_factory=list)
    templates: dict[int, _CardTemplate] = field(default_factory=dict)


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
            names = set(archive.namelist())
            collection_info = next(
                (archive.getinfo(name) for name in ("collection.anki21b", "collection.anki21", "collection.anki2") if name in names),
                None,
            )
            if collection_info is None:
                raise ValueError("Archive contains neither collection.anki2 nor collection.anki21b")
            if collection_info.file_size > MAX_COLLECTION_BYTES:
                raise ValueError("Anki collection exceeds the 300 MiB safety limit")

            collection_path = temp_dir / "collection.sqlite"
            raw_collection = archive.read(collection_info)
            if raw_collection.startswith(ZSTD_MAGIC) or collection_info.filename.endswith(".anki21b"):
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


def _maybe_decompress_zstd(raw: bytes, limit: int = MAX_MEDIA_BYTES) -> bytes:
    if not raw.startswith(ZSTD_MAGIC):
        return raw
    out = io.BytesIO()
    total = 0
    try:
        with zstandard.ZstdDecompressor().stream_reader(io.BytesIO(raw)) as reader:
            while chunk := reader.read(64 * 1024):
                total += len(chunk)
                if total > limit:
                    raise ValueError("Compressed Anki entry exceeds safety limit")
                out.write(chunk)
        return out.getvalue()
    except zstandard.ZstdError:
        return raw


def _read_protobuf_fields(data: bytes):
    offset = 0
    length = len(data)

    def read_varint() -> int:
        nonlocal offset
        value = 0
        shift = 0
        while offset < length and shift < 64:
            byte = data[offset]
            offset += 1
            value |= (byte & 0x7F) << shift
            if not (byte & 0x80):
                return value
            shift += 7
        raise ValueError("Malformed Anki protobuf varint")

    while offset < length:
        tag = read_varint()
        field_num = tag >> 3
        wire_type = tag & 7
        if wire_type == 0:
            yield field_num, wire_type, b"", read_varint()
        elif wire_type == 1:
            if offset + 8 > length:
                raise ValueError("Malformed Anki protobuf fixed64")
            offset += 8
        elif wire_type == 2:
            size = read_varint()
            if size < 0 or offset + size > length:
                raise ValueError("Malformed Anki protobuf bytes")
            payload = data[offset : offset + size]
            offset += size
            yield field_num, wire_type, payload, 0
        elif wire_type == 5:
            if offset + 4 > length:
                raise ValueError("Malformed Anki protobuf fixed32")
            offset += 4
        else:
            raise ValueError(f"Unsupported Anki protobuf wire type: {wire_type}")


def _decode_media_protobuf(data: bytes) -> dict[str, str]:
    manifest: dict[str, str] = {}
    idx = 0
    for field_num, wire_type, payload, _ in _read_protobuf_fields(data):
        if field_num == 1 and wire_type == 2:
            name = ""
            for inner_num, inner_wire, inner_payload, _ in _read_protobuf_fields(payload):
                if inner_num == 1 and inner_wire == 2:
                    name = inner_payload.decode("utf-8", errors="replace")
            if name:
                manifest[str(idx)] = name
            idx += 1
    return manifest


def _decode_notetype_config(data: bytes) -> tuple[bool, str]:
    is_cloze = False
    css = ""
    for field_num, wire_type, payload, varint in _read_protobuf_fields(data):
        if field_num == 1 and wire_type == 0:
            is_cloze = varint == 1
        elif field_num == 3 and wire_type == 2:
            css = payload.decode("utf-8", errors="replace")
    return is_cloze, css


def _decode_template_config(data: bytes) -> tuple[str, str]:
    question = ""
    answer = ""
    for field_num, wire_type, payload, _ in _read_protobuf_fields(data):
        if wire_type == 2:
            if field_num == 1:
                question = payload.decode("utf-8", errors="replace")
            elif field_num == 2:
                answer = payload.decode("utf-8", errors="replace")
    return question, answer


def _extract_media(archive: zipfile.ZipFile, temp_dir: Path) -> dict[str, ExtractedMedia]:
    try:
        raw_manifest = archive.read("media")
    except KeyError:
        return {}
    decoded_manifest = _maybe_decompress_zstd(raw_manifest, limit=MAX_COLLECTION_BYTES)
    text_manifest = decoded_manifest.decode("utf-8", errors="replace").strip()
    if not decoded_manifest or not text_manifest:
        manifest: dict[str, str] = {}
    elif text_manifest.startswith("{"):
        parsed_json = json.loads(text_manifest)
        if not isinstance(parsed_json, dict):
            raise ValueError("Invalid Anki media manifest")
        manifest = {str(k): str(v) for k, v in parsed_json.items() if isinstance(v, str)}
    else:
        manifest = _decode_media_protobuf(decoded_manifest)

    by_name: dict[str, ExtractedMedia] = {}
    by_reference: dict[str, ExtractedMedia] = {}
    total = 0
    for number, untrusted_name in sorted(manifest.items(), key=lambda item: int(item[0]) if str(item[0]).isdigit() else 2**63):
        name = _basename(untrusted_name)
        if not name:
            continue
        try:
            info = archive.getinfo(str(number))
        except KeyError:
            continue
        if info.file_size > MAX_MEDIA_BYTES:
            raise ValueError(f"Anki media file exceeds the 100 MiB safety limit: {name}")
        total += info.file_size
        if total > MAX_UNCOMPRESSED_BYTES:
            raise ValueError("Anki media exceeds the 500 MiB safety limit")
        content = _maybe_decompress_zstd(archive.read(info), limit=MAX_MEDIA_BYTES)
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


def _read_decks(connection: sqlite3.Connection, tables: set[str]) -> dict[int, str]:
    if "decks" in tables:
        return {
            int(deck_id): str(name).replace("\x1f", "::")
            for deck_id, name in connection.execute("SELECT id, name FROM decks")
        }
    if "col" in tables:
        columns = {row[1] for row in connection.execute("PRAGMA table_info(col)")}
        if "decks" in columns:
            row = connection.execute("SELECT decks FROM col LIMIT 1").fetchone()
            if row and row[0]:
                raw_decks = json.loads(row[0])
                if isinstance(raw_decks, dict):
                    return {
                        int(k): str(v.get("name", "")).replace("\x1f", "::")
                        for k, v in raw_decks.items()
                        if str(k).isdigit() and isinstance(v, dict)
                    }
    return {}


def _read_models(connection: sqlite3.Connection, tables: set[str]) -> dict[int, _Model]:
    if {"notetypes", "fields", "templates"}.issubset(tables):
        nt_cols = {row[1] for row in connection.execute("PRAGMA table_info(notetypes)")}
        has_cfg = "config" in nt_cols
        query = "SELECT id, name, config FROM notetypes" if has_cfg else "SELECT id, name FROM notetypes"
        nt_info: dict[int, tuple[str, bool, str]] = {}
        for row in connection.execute(query):
            nt_id = int(row[0])
            name = str(row[1])
            is_cloze, css = _decode_notetype_config(row[2]) if has_cfg and row[2] else (False, "")
            nt_info[nt_id] = (name, is_cloze, css)

        fields_by_nt: dict[int, list[tuple[int, str]]] = {}
        for ntid, ord_num, name in connection.execute("SELECT ntid, ord, name FROM fields"):
            fields_by_nt.setdefault(int(ntid), []).append((int(ord_num), str(name)))

        tmpls_by_nt: dict[int, dict[int, _CardTemplate]] = {}
        for ntid, ord_num, name, cfg in connection.execute("SELECT ntid, ord, name, config FROM templates"):
            qfmt, afmt = _decode_template_config(cfg)
            tmpls_by_nt.setdefault(int(ntid), {})[int(ord_num)] = _CardTemplate(int(ord_num), str(name), qfmt, afmt)

        models: dict[int, _Model] = {}
        for nt_id, (name, is_cloze, css) in nt_info.items():
            flds = [fname for _, fname in sorted(fields_by_nt.get(nt_id, []), key=lambda item: item[0])]
            tmpls = tmpls_by_nt.get(nt_id, {})
            cloze_flag = (
                is_cloze
                or "cloze" in name.casefold()
                or any("{{cloze:" in t.question_format.casefold() for t in tmpls.values())
            )
            models[nt_id] = _Model(name=name, cloze=cloze_flag, css=css, fields=flds, templates=tmpls)
        return models

    models = {}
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
                            name = str(value.get("name", ""))
                            css = str(value.get("css", ""))
                            flds = [
                                str(f.get("name", ""))
                                for f in sorted(value.get("flds", []), key=lambda item: int(item.get("ord", 0)))
                                if isinstance(f, dict)
                            ]
                            tmpls = {
                                int(t.get("ord", i)): _CardTemplate(
                                    ordinal=int(t.get("ord", i)),
                                    name=str(t.get("name", "")),
                                    question_format=str(t.get("qfmt", "")),
                                    answer_format=str(t.get("afmt", "")),
                                )
                                for i, t in enumerate(value.get("tmpls", []))
                                if isinstance(t, dict)
                            }
                            cloze_flag = (
                                value.get("type") == 1
                                or "cloze" in name.casefold()
                                or any("{{cloze:" in t.question_format.casefold() for t in tmpls.values())
                            )
                            models[int(key)] = _Model(name=name, cloze=cloze_flag, css=css, fields=flds, templates=tmpls)
    return models


def _read_cards(collection_path: Path, media_by_name: dict[str, ExtractedMedia]) -> list[ParsedCard]:
    connection = sqlite3.connect(f"file:{collection_path.as_posix()}?mode=ro", uri=True)
    try:
        tables = {row[0] for row in connection.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        if "notes" not in tables or "cards" not in tables:
            raise ValueError("Anki collection is missing notes or cards tables")
        models = _read_models(connection, tables)
        decks = _read_decks(connection, tables)

        card_cols = {row[1] for row in connection.execute("PRAGMA table_info(cards)")}
        card_query = "SELECT nid, ord, did FROM cards ORDER BY nid, ord" if "did" in card_cols else "SELECT nid, ord, 0 FROM cards ORDER BY nid, ord"
        slots_by_note: dict[int, list[tuple[int, int]]] = {}
        for note_id, ordinal, deck_id in connection.execute(card_query):
            slots_by_note.setdefault(int(note_id), []).append((int(ordinal), int(deck_id)))

        parsed: list[ParsedCard] = []
        for note_id, guid, model_id, raw_tags, raw_fields in connection.execute(
            "SELECT id, guid, mid, tags, flds FROM notes ORDER BY id"
        ):
            raw_split = str(raw_fields or "").split("\x1f")
            sanitized_fields = [_sanitize_field_html(f) for f in raw_split]
            model = models.get(int(model_id)) or _Model(
                name="Basic",
                cloze=False,
                css="",
                fields=[f"Field{i + 1}" for i in range(len(sanitized_fields))],
                templates={},
            )
            field_values: dict[str, str] = {f"Field{i + 1}": val for i, val in enumerate(sanitized_fields)}
            for idx, fname in enumerate(model.fields):
                if idx < len(sanitized_fields):
                    field_values[fname] = sanitized_fields[idx]

            tags = list(dict.fromkeys(str(raw_tags or "").split()))
            slots = slots_by_note.get(int(note_id), [])
            cloze_matches = [m for f in sanitized_fields for m in CLOZE.finditer(f)]

            if cloze_matches or model.cloze:
                parsed.extend(
                    _cloze_cards(str(guid), model, field_values, cloze_matches, tags, slots, decks, media_by_name)
                )
            else:
                has_explicit_slots = bool(slots)
                target_slots = slots or [(ord_num, 0) for ord_num in (sorted(model.templates) or [0])]
                default_front = f"{{{{{model.fields[0] if model.fields else 'Field1'}}}}}"
                other_fields = [f"{{{{{name}}}}}" for name in (model.fields[1:] if len(model.fields) > 1 else ["Field2"])]
                default_back = "<br>".join(other_fields)
                sorted_tmpls = sorted(model.templates.values(), key=lambda t: t.ordinal)

                for ord_num, deck_id in target_slots:
                    template = model.templates.get(ord_num) or (
                        sorted_tmpls[ord_num] if ord_num < len(sorted_tmpls) else _CardTemplate(ord_num, f"Card {ord_num + 1}", default_front, default_back)
                    )
                    deck_name = decks.get(deck_id, "")
                    front_content, front_raw, front_type_answer = _render_template(
                        template.question_format, model, template, deck_name, field_values, tags, "", False, None, media_by_name
                    )
                    if not has_explicit_slots and not front_content.text and not front_content.media:
                        continue
                    back_content, _, back_type_answer = _render_template(
                        template.answer_format, model, template, deck_name, field_values, tags, front_raw, True, None, media_by_name
                    )
                    if back_type_answer is None and front_type_answer is not None:
                        back_content = CardContent(
                            back_content.text, back_content.html, back_content.media, back_content.cloze, front_type_answer, back_content.css
                        )
                    parsed.append(ParsedCard(str(guid), "basic", front_content, back_content, tags, card_ordinal=ord_num))
        return parsed
    finally:
        connection.close()


def _cloze_cards(
    guid: str,
    model: _Model,
    field_values: dict[str, str],
    matches: list[re.Match[str]],
    tags: list[str],
    slots: list[tuple[int, int]],
    decks: dict[int, str],
    media_by_name: dict[str, ExtractedMedia],
) -> list[ParsedCard]:
    grouped: dict[int, list[re.Match[str]]] = {}
    for match in matches:
        grouped.setdefault(int(match.group(1)), []).append(match)
    if not grouped:
        return []
    sorted_numbers = sorted(grouped)
    target_slots = slots or [(idx, 0) for idx in range(len(sorted_numbers))]
    template = model.templates.get(0) or next(iter(model.templates.values()), None) or _CardTemplate(
        0,
        "Cloze",
        f"{{{{cloze:{model.fields[0] if model.fields else 'Field1'}}}}}",
        f"{{{{cloze:{model.fields[0] if model.fields else 'Field1'}}}}}",
    )

    result: list[ParsedCard] = []
    for ord_num, deck_id in target_slots:
        if (ord_num + 1) in grouped:
            number = ord_num + 1
        elif ord_num < len(sorted_numbers):
            number = sorted_numbers[ord_num]
        else:
            continue
        selected_match = grouped[number][0]
        answer = selected_match.group(2)
        hint = selected_match.group(3) or None
        deck_name = decks.get(deck_id, "")

        front_content, front_raw, _ = _render_template(
            template.question_format, model, template, deck_name, field_values, tags, "", False, number, media_by_name
        )
        cloze_meta: dict[str, object] = {
            "number": number,
            "answer": _plain_text(answer),
            **({"hint": _plain_text(hint)} if hint else {}),
        }
        front_content = CardContent(
            front_content.text,
            front_content.html,
            front_content.media,
            cloze_meta,
            front_content.type_answer,
            front_content.css,
        )
        back_content, _, _ = _render_template(
            template.answer_format, model, template, deck_name, field_values, tags, front_raw, True, number, media_by_name
        )
        result.append(ParsedCard(guid, "cloze", front_content, back_content, tags, card_ordinal=ord_num))
    return result


def _sanitize_field_html(raw: str) -> str:
    if not raw or not raw.strip():
        return ""
    soup = BeautifulSoup(raw, "html.parser")
    for element in soup.find_all(list(UNSAFE_TAGS) + ["style", "anki-media"]):
        element.decompose()
    _strip_unsafe_attrs(soup)
    return soup.body.decode_contents() if soup.body else soup.decode_contents()


def _strip_unsafe_attrs(soup: BeautifulSoup) -> None:
    for tag in soup.find_all(True):
        if not isinstance(tag, Tag):
            continue
        for attr in list(tag.attrs):
            low = attr.lower()
            val = str(tag.attrs[attr]).strip()
            if low.startswith("on"):
                del tag.attrs[attr]
            elif low in {"href", "src", "xlink:href", "action"}:
                scheme = urlsplit(val).scheme.casefold()
                is_data_img = val.casefold().startswith("data:image/")
                if scheme and scheme not in SAFE_SCHEMES and not is_data_img:
                    del tag.attrs[attr]


def _render_template(
    template_format: str,
    model: _Model,
    template: _CardTemplate,
    deck_name: str,
    field_values: dict[str, str],
    tags: list[str],
    front_side_html: str,
    is_answer: bool,
    cloze_number: int | None,
    media_by_name: dict[str, ExtractedMedia],
) -> tuple[CardContent, str, str | None]:
    state: dict[str, str | None] = {"type_answer": None}

    def resolve_field(name: str) -> str:
        low = name.casefold()
        if low == "tags":
            return " ".join(tags)
        if low == "type":
            return model.name
        if low == "card":
            return template.name
        if low == "frontside":
            return front_side_html
        if low == "deck":
            return deck_name
        if low == "subdeck":
            return deck_name.rsplit("::", 1)[-1] if deck_name else ""
        if low == "cardflag":
            return ""
        if name in field_values:
            return field_values[name]
        for key, value in field_values.items():
            if key.casefold() == low:
                return value
        return ""

    def is_truthy(section_name: str) -> bool:
        parts = [p.strip() for p in section_name.split(":") if p.strip()]
        if not parts:
            return False
        raw = resolve_field(parts[-1])
        if any(p.casefold() in {"cloze", "cloze-only"} for p in parts[:-1]):
            if cloze_number is None:
                return bool(CLOZE.search(raw))
            return any(int(m.group(1)) == cloze_number for m in CLOZE.finditer(raw))
        if not raw.strip():
            return False
        return bool(_plain_text(raw) or "<img" in raw.casefold() or "<svg" in raw.casefold() or SOUND.search(raw))

    def eval_var(expr: str) -> str:
        if expr.casefold().startswith("tts "):
            return ""
        parts = [p.strip() for p in expr.split(":")]
        field_name = parts[-1]
        filters = [p.casefold() for p in parts[:-1]]
        value = resolve_field(field_name)
        for flt in reversed(filters):
            if flt == "type":
                plain = _plain_text(value)
                if state["type_answer"] is None and plain:
                    state["type_answer"] = plain
                if is_answer:
                    escaped = html.escape(plain, quote=True)
                    value = f'<div class="anki-type-answer" data-expected="{escaped}">{escaped}</div>'
                else:
                    value = ""
            elif flt == "text":
                value = html.escape(_plain_text(value), quote=False)
            elif flt == "cloze":
                value = _render_cloze_filter(value, cloze_number, is_answer, cloze_only=False)
            elif flt == "cloze-only":
                value = _render_cloze_filter(value, cloze_number, is_answer, cloze_only=True)
            elif flt == "hint":
                if value.strip():
                    value = f'<details class="anki-hint"><summary>{html.escape(field_name)}</summary><div class="anki-hint-body">{value}</div></details>'
            elif flt == "furigana":
                value = FURIGANA.sub(r"<ruby><rb>\1</rb><rt>\2</rt></ruby>", value)
            elif flt == "kana":
                value = FURIGANA.sub(r"\2", value)
            elif flt == "kanji":
                value = KANJI.sub("", value)
        return value

    def find_section_end(src: str, start: int, target: str) -> tuple[int, int] | None:
        depth = 1
        cursor = start
        while cursor < len(src):
            op = src.find("{{", cursor)
            if op < 0:
                return None
            cl = src.find("}}", op + 2)
            if cl < 0:
                return None
            tok = src[op + 2 : cl].strip()
            if tok.startswith(("#", "^")):
                if tok[1:].strip().casefold() == target.casefold():
                    depth += 1
            elif tok.startswith("/"):
                if tok[1:].strip().casefold() == target.casefold():
                    depth -= 1
                    if depth == 0:
                        return op, cl + 2
            cursor = cl + 2
        return None

    def eval_mustache(src: str) -> str:
        out: list[str] = []
        idx = 0
        while idx < len(src):
            op = src.find("{{", idx)
            if op < 0:
                out.append(src[idx:])
                break
            out.append(src[idx:op])
            cl = src.find("}}", op + 2)
            if cl < 0:
                out.append(src[op:])
                break
            tok = src[op + 2 : cl].strip()
            idx = cl + 2
            if tok.startswith("!"):
                continue
            if tok.startswith(("#", "^")):
                negated = tok.startswith("^")
                sec_name = tok[1:].strip()
                end = find_section_end(src, idx, sec_name)
                if end is None:
                    continue
                body = src[idx : end[0]]
                idx = end[1]
                if is_truthy(sec_name) != negated:
                    out.append(eval_mustache(body))
            elif tok.startswith("/"):
                continue
            else:
                out.append(eval_var(tok))
        return "".join(out)

    expanded = eval_mustache(template_format)
    content = _normalize_html(expanded, model.css, media_by_name)
    content = CardContent(
        content.text,
        content.html,
        content.media,
        content.cloze,
        state["type_answer"],
        content.css,
    )
    return content, expanded, state["type_answer"]


def _render_cloze_filter(raw: str, cloze_number: int | None, is_answer: bool, cloze_only: bool) -> str:
    if cloze_only and cloze_number is not None:
        parts = []
        for m in CLOZE.finditer(raw):
            if int(m.group(1)) == cloze_number:
                parts.append(f'<span class="cloze">{m.group(2)}</span>' if is_answer else "<span>[...]</span>")
        return " ".join(parts)

    def repl(match: re.Match[str]) -> str:
        if int(match.group(1)) == cloze_number:
            return f'<span class="cloze">{match.group(2)}</span>' if is_answer else "<span>[...]</span>"
        return match.group(2)

    return CLOZE.sub(repl, raw)


def _normalize_html(source: str, model_css: str, media_by_name: dict[str, ExtractedMedia]) -> CardContent:
    media_refs: list[str] = []

    def resolve(name: str) -> ExtractedMedia | None:
        normalized = _basename(unquote(name.strip()).split("?", 1)[0].split("#", 1)[0])
        return media_by_name.get(normalized) or media_by_name.get(normalized.casefold())

    def rewrite_css_urls(css_text: str) -> str:
        def repl(m: re.Match[str]) -> str:
            raw_url = m.group(2).strip()
            if raw_url.casefold().startswith(("data:", "http://", "https://")):
                return m.group(0)
            media = resolve(raw_url)
            if media is None:
                return m.group(0)
            media_refs.append(media.reference)
            return f'url("https://appassets.androidplatform.net/media/{media.reference}")'

        return CSS_URL.sub(repl, css_text)

    def replace_sound(match: re.Match[str]) -> str:
        media = resolve(match.group(1))
        if media is None:
            return ""
        media_refs.append(media.reference)
        return f'<anki-media src="{html.escape(media.reference, quote=True)}" kind="audio"></anki-media>'

    soup = BeautifulSoup(source, "html.parser")
    inline_styles: list[str] = []
    for style_tag in list(soup.find_all("style")):
        text = style_tag.get_text()
        if text.strip():
            inline_styles.append(text.strip())
        style_tag.decompose()
    for element in soup.find_all(list(UNSAFE_TAGS)):
        element.decompose()
    _strip_unsafe_attrs(soup)

    combined_css = rewrite_css_urls("\n".join([s for s in [model_css.strip(), *inline_styles] if s])).strip() or None

    for image in list(soup.find_all("img")):
        media = resolve(str(image.get("src", "")))
        if media is None:
            image.decompose()
            continue
        replacement = soup.new_tag("anki-media", src=media.reference, kind="image")
        image.replace_with(replacement)
        media_refs.append(media.reference)

    for el in list(soup.find_all(["audio", "source"])):
        src = str(el.get("src", ""))
        if src:
            media = resolve(src)
            if media is not None:
                media_refs.append(media.reference)
                el.replace_with(soup.new_tag("anki-media", src=media.reference, kind="audio"))
                continue
        el.decompose()

    for tag in soup.find_all(attrs={"style": True}):
        tag["style"] = rewrite_css_urls(str(tag["style"]))

    body = soup.body.decode_contents() if soup.body else soup.decode_contents()
    body = SOUND.sub(replace_sound, body)
    final_soup = BeautifulSoup(body, "html.parser")
    for element in final_soup.find_all(list(UNSAFE_TAGS)):
        element.decompose()
    _strip_unsafe_attrs(final_soup)
    for el in final_soup.find_all("anki-media"):
        ref = str(el.get("src", "")).strip()
        if ref:
            media_refs.append(ref)

    final_html = (final_soup.body.decode_contents() if final_soup.body else final_soup.decode_contents()).strip()
    text = _plain_text(final_html)
    safe_media = list(dict.fromkeys(media_refs))
    return CardContent(text, final_html, safe_media, css=combined_css)


def _plain_text(value: str | None) -> str:
    if not value:
        return ""
    soup = BeautifulSoup(value, "html.parser")
    for tag in soup.find_all(["script", "style", "anki-media"]):
        tag.decompose()
    for br in soup.find_all(["br", "hr"]):
        br.replace_with("\n")
    for block in soup.find_all(["p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote"]):
        block.append("\n")
    text = soup.get_text("", strip=False).replace("\xa0", " ")
    text = re.sub(r"[\t ]+", " ", text)
    text = re.sub(r" *\n *", "\n", text)
    return re.sub(r"\n{3,}", "\n\n", text).strip()


def _basename(name: str) -> str:
    normalized = unicodedata.normalize("NFC", name.replace("\\", "/"))
    return normalized.rsplit("/", 1)[-1]


def _safe_extension(name: str) -> str:
    extension = _basename(name).rsplit(".", 1)[-1].lower() if "." in _basename(name) else "bin"
    return extension if re.fullmatch(r"[a-z0-9]{1,10}", extension) else "bin"
