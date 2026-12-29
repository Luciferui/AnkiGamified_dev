"""Integration tests for the PostgreSQL / Supabase database layer.

Covers:
1. Ordered SQL migration execution and schema/index/bucket verification.
2. RLS enforcement and SECURITY DEFINER RPC deck-membership guards.
3. Bayesian global_difficulty convergence + response_time_ms capping via
   update_card_global_difficulty() trigger on review_logs.
4. Idempotence of sync_push_reviews() under duplicate offline replay,
   plus user_card_states, streaks, total_xp, and sync_pull_delta().
5. Exact accuracy of all get_deck_leaderboard() indicators across 3 users.
"""

from __future__ import annotations

import json
import os
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from typing import Iterator
from urllib.parse import urlparse

import psycopg
import pytest

from dotenv import load_dotenv

from backend.app.db import REPO_ROOT, apply_migrations, get_db_connection


@contextmanager
def as_authenticated(cur: psycopg.Cursor, user_id: uuid.UUID | None) -> Iterator[None]:
    """Switch the current transaction to Supabase's `authenticated` role with JWT sub claim."""
    cur.execute("SET LOCAL ROLE authenticated;")
    if user_id is None:
        cur.execute("SELECT set_config('request.jwt.claim.sub', '', true);")
        cur.execute("SELECT set_config('request.jwt.claims', '{}', true);")
    else:
        cur.execute("SELECT set_config('request.jwt.claim.sub', %s, true);", (str(user_id),))
        cur.execute(
            "SELECT set_config('request.jwt.claims', %s, true);",
            (json.dumps({"sub": str(user_id), "role": "authenticated"}),),
        )
    try:
        yield
    finally:
        if cur.connection.info.transaction_status != psycopg.pq.TransactionStatus.INERROR:
            cur.execute("RESET ROLE;")
            cur.execute("SELECT set_config('request.jwt.claim.sub', '', true);")
            cur.execute("SELECT set_config('request.jwt.claims', '', true);")


def _expect_pg_raise(cur: psycopg.Cursor, match: str, query: str, params: tuple) -> None:
    """Execute a statement inside a savepoint and assert it raises a PostgreSQL RaiseException."""
    cur.execute("SAVEPOINT expected_err;")
    try:
        with pytest.raises(psycopg.errors.RaiseException, match=match):
            cur.execute(query, params)
    finally:
        cur.execute("ROLLBACK TO SAVEPOINT expected_err;")
        cur.execute("RELEASE SAVEPOINT expected_err;")


def _seed_user(cur: psycopg.Cursor, username_prefix: str) -> uuid.UUID:
    uid = uuid.uuid4()
    unique_name = f"{username_prefix}_{uid.hex[:8]}"
    cur.execute(
        """
        INSERT INTO auth.users (id, aud, role, email)
        VALUES (%s, 'authenticated', 'authenticated', %s);
        """,
        (uid, f"{unique_name}@example.test"),
    )
    cur.execute(
        """
        INSERT INTO public.profiles (id, username, total_xp)
        VALUES (%s, %s, 0);
        """,
        (uid, unique_name),
    )
    return uid


def _seed_deck(
    cur: psycopg.Cursor,
    owner_id: uuid.UUID,
    title: str,
    member_ids: list[uuid.UUID] | None = None,
    is_public: bool = False,
) -> uuid.UUID:
    deck_id = uuid.uuid4()
    cur.execute(
        """
        INSERT INTO public.decks (id, title, description, owner_id, is_public)
        VALUES (%s, %s, 'Integration test deck', %s, %s);
        """,
        (deck_id, title, owner_id, is_public),
    )
    cur.execute(
        """
        INSERT INTO public.deck_members (deck_id, user_id, role)
        VALUES (%s, %s, 'owner');
        """,
        (deck_id, owner_id),
    )
    for member_id in member_ids or []:
        if member_id != owner_id:
            cur.execute(
                """
                INSERT INTO public.deck_members (deck_id, user_id, role)
                VALUES (%s, %s, 'editor');
                """,
                (deck_id, member_id),
            )
    return deck_id


def _seed_card(
    cur: psycopg.Cursor,
    deck_id: uuid.UUID,
    author_id: uuid.UUID,
    front_text: str,
    back_text: str,
    status: str = "active",
) -> uuid.UUID:
    card_id = uuid.uuid4()
    cur.execute(
        """
        INSERT INTO public.cards (
          id, deck_id, author_id, anki_note_guid, card_type, front_json, back_json, status
        )
        VALUES (%s, %s, %s, %s, 'basic', %s::jsonb, %s::jsonb, %s);
        """,
        (
            card_id,
            deck_id,
            author_id,
            f"guid_{card_id.hex[:12]}",
            json.dumps({"text": front_text, "html": front_text, "media": []}),
            json.dumps({"text": back_text, "html": back_text, "media": []}),
            status,
        ),
    )
    return card_id


def _make_review_payload(
    card_id: uuid.UUID,
    rating: int,
    response_time_ms: int,
    reviewed_at: datetime,
    xp_earned: int = 10,
    combo_count: int = 1,
    scheduled_days: float = 1.0,
    elapsed_days: float = 0.0,
    review_id: uuid.UUID | None = None,
    extra_fields: dict | None = None,
) -> dict:
    payload = {
        "id": str(review_id or uuid.uuid4()),
        "card_id": str(card_id),
        "rating": rating,
        "response_time_ms": response_time_ms,
        "combo_count": combo_count,
        "xp_earned": xp_earned,
        "scheduled_days": scheduled_days,
        "elapsed_days": elapsed_days,
        "reviewed_at": reviewed_at.isoformat(),
    }
    if extra_fields:
        payload.update(extra_fields)
    return payload


@pytest.fixture(scope="module")
def db_migrated() -> Iterator[psycopg.Connection]:
    """Apply migrations only to a configured non-production integration database."""
    load_dotenv(REPO_ROOT / ".env")
    test_url = os.environ.get("ANKI_TEST_DATABASE_URL")
    database_url = test_url or os.environ.get("DATABASE_URL")
    if not database_url:
        pytest.skip("Database integration tests need DATABASE_URL or ANKI_TEST_DATABASE_URL")

    parsed = urlparse(database_url)
    host = parsed.hostname or ""
    configured_project = os.environ.get("SUPABASE_URL", "https://qgsrqhjqfwhjswfqbmgf.supabase.co")
    project_ref = (urlparse(configured_project).hostname or "").split(".")[0]
    targets_production = bool(project_ref) and (
        project_ref in host or (parsed.username or "").endswith(f".{project_ref}")
    )
    if targets_production:
        pytest.skip("Database integration tests are disabled for the configured production Supabase project")
    if test_url:
        os.environ["DATABASE_URL"] = test_url

    with get_db_connection() as conn:
        applied = apply_migrations(conn)
        assert applied == [
            "20261201000000_initial_schema.sql",
            "20261201000001_global_difficulty_trigger.sql",
            "20261201000002_rpc_sync_and_leaderboard.sql",
            "20261201000003_internal_rpc_permissions.sql",
            "20261201000004_global_leaderboard_and_decks_catalog.sql",
        ]
        # Verify idempotent re-application succeeds cleanly
        apply_migrations(conn)
        yield conn


@pytest.fixture()
def sandbox(db_migrated: psycopg.Connection) -> Iterator[tuple[psycopg.Connection, list[uuid.UUID]]]:
    """Provide a connection and track test user IDs for guaranteed cleanup."""
    created_users: list[uuid.UUID] = []
    try:
        yield db_migrated, created_users
    finally:
        db_migrated.rollback()
        if created_users:
            with db_migrated.cursor() as cur:
                cur.execute("DELETE FROM auth.users WHERE id = ANY(%s);", (created_users,))
            db_migrated.commit()


def test_schema_objects_indexes_and_bucket(db_migrated: psycopg.Connection) -> None:
    """Verify all tables, performance indexes, triggers, functions, and card-media bucket exist."""
    with db_migrated.cursor() as cur:
        cur.execute(
            """
            SELECT table_name
            FROM information_schema.tables
            WHERE table_schema = 'public';
            """
        )
        tables = {row[0] for row in cur.fetchall()}
        assert {
            "profiles",
            "decks",
            "deck_members",
            "cards",
            "card_flags",
            "user_card_states",
            "review_logs",
        }.issubset(tables)

        cur.execute(
            """
            SELECT indexname
            FROM pg_indexes
            WHERE schemaname = 'public';
            """
        )
        indexes = {row[0] for row in cur.fetchall()}
        assert {
            "idx_cards_deck_updated",
            "idx_ucs_user_deck_due",
            "idx_ucs_deck_user",
            "idx_ucs_deck_updated",
            "idx_revlog_deck_user_time",
            "idx_revlog_card",
        }.issubset(indexes)

        cur.execute(
            """
            SELECT proname
            FROM pg_proc p
            JOIN pg_namespace n ON n.oid = p.pronamespace
            WHERE n.nspname = 'public';
            """
        )
        functions = {row[0] for row in cur.fetchall()}
        assert {
            "set_updated_at",
            "update_card_global_difficulty",
            "sync_push_reviews",
            "sync_pull_delta",
            "sync_delta",
            "get_deck_leaderboard",
            "get_global_leaderboard",
            "get_decks_catalog",
            "join_deck_from_catalog",
        }.issubset(functions)

        for signature in (
            "public.get_global_leaderboard()",
            "public.get_decks_catalog(text)",
            "public.join_deck_from_catalog(uuid)",
        ):
            cur.execute(
                "SELECT has_function_privilege('authenticated', %s, 'EXECUTE'), "
                "has_function_privilege('service_role', %s, 'EXECUTE'), "
                "has_function_privilege('anon', %s, 'EXECUTE');",
                (signature, signature, signature),
            )
            assert cur.fetchone() == (True, True, False)

        cur.execute("SELECT public FROM storage.buckets WHERE id = 'card-media';")
        row = cur.fetchone()
        assert row is not None and row[0] is True


def test_rls_and_rpc_security_guards(sandbox: tuple[psycopg.Connection, list[uuid.UUID]]) -> None:
    """Verify RLS isolates non-members and SECURITY DEFINER RPCs enforce deck membership."""
    conn, created_users = sandbox
    with conn.cursor() as cur:
        alice = _seed_user(cur, "alice")
        outsider = _seed_user(cur, "outsider")
        created_users.extend([alice, outsider])

        deck_id = _seed_deck(cur, alice, "Private Deck", [alice], is_public=False)
        card_id = _seed_card(cur, deck_id, alice, "Q1", "A1")
        conn.commit()

        # Unauthenticated calls must fail
        with as_authenticated(cur, None):
            _expect_pg_raise(
                cur, "Unauthorized", "SELECT public.sync_pull_delta(%s, NULL);", (deck_id,)
            )
            _expect_pg_raise(
                cur, "Unauthorized", "SELECT * FROM public.get_deck_leaderboard(%s);", (deck_id,)
            )
            _expect_pg_raise(
                cur, "Unauthorized", "SELECT public.sync_push_reviews('[]'::jsonb);", ()
            )

        # Authenticated non-member cannot query private deck/cards via RLS or call RPCs
        with as_authenticated(cur, outsider):
            cur.execute("SELECT count(*) FROM public.decks WHERE id = %s;", (deck_id,))
            assert cur.fetchone()[0] == 0

            cur.execute("SELECT count(*) FROM public.cards WHERE deck_id = %s;", (deck_id,))
            assert cur.fetchone()[0] == 0

            _expect_pg_raise(
                cur, "Forbidden", "SELECT public.sync_pull_delta(%s, NULL);", (deck_id,)
            )
            _expect_pg_raise(
                cur, "Forbidden", "SELECT * FROM public.get_deck_leaderboard(%s);", (deck_id,)
            )

            review = _make_review_payload(
                card_id=card_id,
                rating=3,
                response_time_ms=1500,
                reviewed_at=datetime.now(timezone.utc),
            )
            _expect_pg_raise(
                cur,
                "Forbidden",
                "SELECT public.sync_push_reviews(%s::jsonb);",
                (json.dumps([review]),),
            )

        # Authenticated member can query deck/members/cards without RLS recursion
        with as_authenticated(cur, alice):
            cur.execute("SELECT count(*) FROM public.deck_members WHERE deck_id = %s;", (deck_id,))
            assert cur.fetchone()[0] == 1
            cur.execute("SELECT count(*) FROM public.cards WHERE deck_id = %s;", (deck_id,))
            assert cur.fetchone()[0] == 1


def test_global_difficulty_bayesian_smoothing_and_time_cap(
    sandbox: tuple[psycopg.Connection, list[uuid.UUID]],
) -> None:
    """Verify Bayesian prior (weight 5 at 5.0) prevents early spikes and caps response_time_ms at 20s."""
    conn, created_users = sandbox
    with conn.cursor() as cur:
        u1 = _seed_user(cur, "u1")
        created_users.append(u1)
        deck_id = _seed_deck(cur, u1, "Smoothing Deck", [u1])
        card_20s = _seed_card(cur, deck_id, u1, "Cap 20s", "A")
        card_120s = _seed_card(cur, deck_id, u1, "Cap 120s", "A")
        card_fast_easy = _seed_card(cur, deck_id, u1, "Fast Easy", "A")
        card_slow_easy = _seed_card(cur, deck_id, u1, "Slow Easy", "A")
        conn.commit()

        now = datetime(2026, 12, 1, 10, 0, 0, tzinfo=timezone.utc)
        with as_authenticated(cur, u1):
            cur.execute(
                "SELECT public.sync_push_reviews(%s::jsonb);",
                (
                    json.dumps(
                        [
                            _make_review_payload(card_20s, 1, 20_000, now),
                            _make_review_payload(card_120s, 1, 120_000, now),
                            _make_review_payload(card_fast_easy, 4, 500, now),
                            _make_review_payload(card_slow_easy, 4, 19_000, now),
                        ]
                    ),
                ),
            )
        conn.commit()

        cur.execute(
            "SELECT id, global_difficulty, total_reviews FROM public.cards WHERE deck_id = %s;",
            (deck_id,),
        )
        rows = {row[0]: (row[1], row[2]) for row in cur.fetchall()}

        d_20s, c_20s = rows[card_20s]
        d_120s, c_120s = rows[card_120s]
        d_fast, _ = rows[card_fast_easy]
        d_slow, _ = rows[card_slow_easy]

        assert c_20s == 1 and c_120s == 1
        # Capped at 20,000 ms => identical observed difficulty
        assert d_20s == pytest.approx(d_120s, abs=1e-9)
        # Prior weight 5 at 5.0 prevents jumping to 10.0 on first review: (25 + 10) / 6 = 5.8333
        assert d_20s == pytest.approx((25.0 + 10.0) / 6.0, abs=1e-6)
        assert d_20s < 6.5
        # Fast Easy is easier than Slow Easy, and smoothed near 5.0 on 1st review
        assert 4.0 < d_fast < d_slow < 5.0


def test_three_users_convergence_and_sync_idempotence(
    sandbox: tuple[psycopg.Connection, list[uuid.UUID]],
) -> None:
    """Simulate 3 users reviewing the same cards and verify convergence, idempotence, and delta pull."""
    conn, created_users = sandbox
    with conn.cursor() as cur:
        alice = _seed_user(cur, "alice")
        bob = _seed_user(cur, "bob")
        charlie = _seed_user(cur, "charlie")
        created_users.extend([alice, bob, charlie])

        deck_id = _seed_deck(cur, alice, "Shared Kanji", [alice, bob, charlie])
        hard_card = _seed_card(cur, deck_id, alice, "Hard Kanji", "難")
        easy_card = _seed_card(cur, deck_id, bob, "Easy Kanji", "一")
        mixed_card = _seed_card(cur, deck_id, alice, "Mixed Kanji", "中")
        conn.commit()

        t_before_sync = datetime(2026, 11, 28, 0, 0, 0, tzinfo=timezone.utc)
        base_day = datetime(2026, 11, 29, 9, 0, 0, tzinfo=timezone.utc)

        # Each user reviews hard_card 5x (Again, slow) and easy_card 5x (Easy, fast)
        # across 3 consecutive UTC days to exercise multi-day streak calculation as well.
        user_specs = [
            (alice, [(1, 18_000), (1, 22_000), (1, 15_000), (1, 20_000), (1, 19_000)], 4, 800, 3, 2_000),
            (bob, [(1, 20_000), (1, 16_000), (1, 25_000), (1, 17_000), (1, 19_500)], 4, 1_000, 1, 14_000),
            (charlie, [(1, 14_000), (1, 21_000), (1, 18_500), (1, 20_000), (1, 16_500)], 4, 600, 3, 3_500),
        ]

        alice_first_batch: list[dict] = []
        for user_id, hard_attempts, easy_rating, easy_ms, mixed_rating, mixed_ms in user_specs:
            reviews: list[dict] = []
            for idx, (hard_rating, hard_ms) in enumerate(hard_attempts):
                day_offset = min(idx, 2)  # days 0, 1, 2 -> 3-day streak
                ts = base_day + timedelta(days=day_offset, minutes=idx * 5)
                reviews.append(
                    _make_review_payload(
                        card_id=hard_card,
                        rating=hard_rating,
                        response_time_ms=hard_ms,
                        reviewed_at=ts,
                        xp_earned=15,
                        scheduled_days=0.5 if hard_rating == 1 else 2.0,
                    )
                )
                reviews.append(
                    _make_review_payload(
                        card_id=easy_card,
                        rating=easy_rating,
                        response_time_ms=easy_ms,
                        reviewed_at=ts + timedelta(seconds=30),
                        xp_earned=25,
                        scheduled_days=10.0 + idx,
                    )
                )
            reviews.append(
                _make_review_payload(
                    card_id=mixed_card,
                    rating=mixed_rating,
                    response_time_ms=mixed_ms,
                    reviewed_at=base_day + timedelta(days=2, hours=1),
                    xp_earned=20,
                    scheduled_days=3.0 if mixed_rating >= 3 else 0.5,
                )
            )

            if user_id == alice:
                alice_first_batch = reviews

            with as_authenticated(cur, user_id):
                cur.execute("SELECT public.sync_push_reviews(%s::jsonb);", (json.dumps(reviews),))
                res = cur.fetchone()[0]
                assert res["inserted_count"] == 11
                assert res["skipped_count"] == 0
                assert res["xp_credited"] == 5 * 15 + 5 * 25 + 20
            conn.commit()

        # Verify global_difficulty convergence
        cur.execute(
            "SELECT id, global_difficulty, total_reviews FROM public.cards WHERE deck_id = %s;",
            (deck_id,),
        )
        card_stats = {row[0]: (row[1], row[2]) for row in cur.fetchall()}
        hard_diff, hard_cnt = card_stats[hard_card]
        easy_diff, easy_cnt = card_stats[easy_card]
        mixed_diff, mixed_cnt = card_stats[mixed_card]

        assert hard_cnt == 15
        assert easy_cnt == 15
        assert mixed_cnt == 3
        assert 8.0 <= hard_diff <= 10.0, f"Expected hard_card difficulty in [8, 10], got {hard_diff}"
        assert 1.0 <= easy_diff <= 3.0, f"Expected easy_card difficulty in [1, 3], got {easy_diff}"
        assert easy_diff < mixed_diff < hard_diff

        # Capture Alice's full state before offline double-send
        cur.execute("SELECT total_xp FROM public.profiles WHERE id = %s;", (alice,))
        alice_xp_before = cur.fetchone()[0]
        cur.execute(
            "SELECT current_streak, longest_streak, last_studied_date FROM public.deck_members WHERE deck_id = %s AND user_id = %s;",
            (deck_id, alice),
        )
        alice_streak_before = cur.fetchone()
        assert alice_streak_before[0] == 3 and alice_streak_before[1] == 3

        cur.execute(
            """
            SELECT card_id, state, stability, difficulty, reps, lapses, interval_days
            FROM public.user_card_states
            WHERE user_id = %s AND deck_id = %s
            ORDER BY card_id;
            """,
            (alice, deck_id),
        )
        alice_ucs_before = cur.fetchall()
        cur.execute("SELECT count(*) FROM public.review_logs WHERE user_id = %s;", (alice,))
        alice_logs_before = cur.fetchone()[0]

        # Re-send Alice's exact offline batch (idempotence check)
        with as_authenticated(cur, alice):
            cur.execute("SELECT public.sync_push_reviews(%s::jsonb);", (json.dumps(alice_first_batch),))
            dup_res = cur.fetchone()[0]
            assert dup_res["inserted_count"] == 0
            assert dup_res["skipped_count"] == len(alice_first_batch)
            assert dup_res["xp_credited"] == 0
        conn.commit()

        cur.execute("SELECT total_xp FROM public.profiles WHERE id = %s;", (alice,))
        assert cur.fetchone()[0] == alice_xp_before

        cur.execute(
            "SELECT current_streak, longest_streak, last_studied_date FROM public.deck_members WHERE deck_id = %s AND user_id = %s;",
            (deck_id, alice),
        )
        assert cur.fetchone() == alice_streak_before

        cur.execute(
            """
            SELECT card_id, state, stability, difficulty, reps, lapses, interval_days
            FROM public.user_card_states
            WHERE user_id = %s AND deck_id = %s
            ORDER BY card_id;
            """,
            (alice, deck_id),
        )
        assert cur.fetchall() == alice_ucs_before

        cur.execute("SELECT count(*) FROM public.review_logs WHERE user_id = %s;", (alice,))
        assert cur.fetchone()[0] == alice_logs_before

        cur.execute("SELECT global_difficulty, total_reviews FROM public.cards WHERE id = %s;", (hard_card,))
        assert cur.fetchone() == (hard_diff, hard_cnt)

        # Verify sync_pull_delta returns updated global_difficulty and only caller's states
        with as_authenticated(cur, bob):
            cur.execute("SELECT public.sync_pull_delta(%s, %s);", (deck_id, t_before_sync))
            delta = cur.fetchone()[0]

        assert "server_time" in delta
        pulled_cards = {c["id"]: c for c in delta["cards"]}
        assert str(hard_card) in pulled_cards
        assert pulled_cards[str(hard_card)]["global_difficulty"] == pytest.approx(hard_diff, abs=1e-6)
        assert pulled_cards[str(hard_card)]["total_reviews"] == 15

        pulled_states = delta["user_card_states"]
        assert len(pulled_states) == 3
        assert all(s["user_id"] == str(bob) for s in pulled_states)

        # Future p_since returns empty delta
        future_since = datetime.now(timezone.utc) + timedelta(minutes=5)
        with as_authenticated(cur, bob):
            cur.execute("SELECT public.sync_pull_delta(%s, %s);", (deck_id, future_since))
            empty_delta = cur.fetchone()[0]
        assert empty_delta["cards"] == []
        assert empty_delta["user_card_states"] == []


def test_get_deck_leaderboard_all_metrics_exact(
    sandbox: tuple[psycopg.Connection, list[uuid.UUID]],
) -> None:
    """Verify every indicator returned by get_deck_leaderboard() across 3 users."""
    conn, created_users = sandbox
    with conn.cursor() as cur:
        alice = _seed_user(cur, "lb_alice")
        bob = _seed_user(cur, "lb_bob")
        charlie = _seed_user(cur, "lb_charlie")
        created_users.extend([alice, bob, charlie])

        deck_id = _seed_deck(cur, alice, "Leaderboard Deck", [alice, bob, charlie])
        other_deck_id = _seed_deck(cur, alice, "Other Deck", [alice])

        # Active cards: c1, c2 authored by Alice; c3 authored by Bob; c4 authored by Alice (unreviewed by others)
        c1 = _seed_card(cur, deck_id, alice, "C1", "A1", status="active")
        c2 = _seed_card(cur, deck_id, alice, "C2", "A2", status="active")
        c3 = _seed_card(cur, deck_id, bob, "C3", "A3", status="active")
        c4_unvalidated = _seed_card(cur, deck_id, alice, "C4", "A4", status="active")
        c5_flagged = _seed_card(cur, deck_id, alice, "C5", "A5", status="flagged")
        c_other = _seed_card(cur, other_deck_id, alice, "Other", "O", status="active")
        conn.commit()

        now = datetime.now(timezone.utc).replace(microsecond=0)

        # Alice:
        # - c1 mastered (stability=120, reviewed 1d ago -> R >= 0.99 >= 0.90), mature Good (elapsed=25, rating=3)
        # - c2 mastered (stability=90, reviewed 1d ago -> R >= 0.99 >= 0.90), mature Easy (elapsed=30, rating=4)
        # - c3 NOT mastered (stability=1.0, reviewed 2d ago -> R < 0.85 < 0.90), mature Again (elapsed=22, rating=1)
        # - c5_flagged reviewed (should be excluded from mastery/active_cards, included in rev_stats)
        # - c_other in other_deck (should NOT count towards deck_id XP/median/retention)
        # Response times in deck_id: [1000, 3000, 25000(->20000), 5000] -> sorted [1000, 3000, 5000, 20000] -> median 4000.0
        # Streaks: 3 consecutive days (now-2d, now-1d, now) -> current_streak=3, longest_streak=3
        # Mature retention: 2 passed (rating >= 2) out of 3 mature reviews = 2/3
        # Deck XP: 30 + 40 + 10 + 5 = 85
        # Note: c3 was reviewed 2 days ago with stability=1.0 (R ~ 0.825 < 0.90),
        # while c1 and c2 were reviewed recently with high stability (R >= 0.99 >= 0.90).
        alice_reviews = [
            _make_review_payload(
                c3, 1, 25_000, now - timedelta(days=2), xp_earned=10, scheduled_days=1.0, elapsed_days=22.0,
                extra_fields={"state": "relearning", "stability": 1.0, "reps": 2, "lapses": 1},
            ),
            _make_review_payload(
                c1, 3, 1_000, now - timedelta(days=1), xp_earned=30, scheduled_days=120.0, elapsed_days=25.0,
                extra_fields={"state": "review", "stability": 120.0, "reps": 3, "lapses": 0},
            ),
            _make_review_payload(
                c2, 4, 3_000, now, xp_earned=40, scheduled_days=90.0, elapsed_days=30.0,
                extra_fields={"state": "review", "stability": 90.0, "reps": 4, "lapses": 0},
            ),
            _make_review_payload(
                c5_flagged, 3, 5_000, now, xp_earned=5, scheduled_days=5.0, elapsed_days=2.0,
                extra_fields={"state": "review", "stability": 5.0, "reps": 1, "lapses": 0},
            ),
            _make_review_payload(
                c_other, 4, 999, now, xp_earned=999, scheduled_days=50.0, elapsed_days=25.0,
            ),
        ]

        # Bob:
        # - Reviews c1 (validates Alice's contribution on c1!) and c5_flagged (does NOT validate because flagged!)
        # - Masters c1 (stability=100, reviewed now -> R=1.0 >= 0.90)
        # - Broken streak: studied now-5d, now-4d (streak=2), missed day, then now (current_streak=1, longest_streak=2)
        # - 1 mature review rating=2 (Hard -> counts as passed! retention=1.0)
        # - Response times: [2000, 4000, 6000] -> median 4000.0
        # - Deck XP: 20 + 25 + 15 = 60
        bob_reviews = [
            _make_review_payload(
                c1, 2, 2_000, now - timedelta(days=5), xp_earned=20, scheduled_days=10.0, elapsed_days=5.0,
                extra_fields={"state": "review", "stability": 10.0, "reps": 1, "lapses": 0},
            ),
            _make_review_payload(
                c5_flagged, 3, 4_000, now - timedelta(days=4), xp_earned=25, scheduled_days=15.0, elapsed_days=10.0,
                extra_fields={"state": "review", "stability": 15.0, "reps": 1, "lapses": 0},
            ),
            _make_review_payload(
                c1, 2, 6_000, now, xp_earned=15, scheduled_days=100.0, elapsed_days=21.0,
                extra_fields={"state": "review", "stability": 100.0, "reps": 2, "lapses": 0},
            ),
        ]

        # Charlie:
        # - Reviews c2 (validates Alice's contribution on c2!) and c3 (validates Bob's contribution on c3!)
        # - 0 mastered cards (both stability=0.5, reviewed 3d ago -> R < 0.90)
        # - 0 mature reviews (elapsed_days < 21.0) -> mature_retention_rate must be None
        # - Response times: [1200, 1800] -> median 1500.0
        # - Streak: 1 day -> current_streak=1, longest_streak=1
        # - Deck XP: 12 + 8 = 20
        charlie_reviews = [
            _make_review_payload(
                c2, 3, 1_200, now - timedelta(days=3), xp_earned=12, scheduled_days=0.5, elapsed_days=1.0,
                extra_fields={"state": "learning", "stability": 0.5, "reps": 1, "lapses": 0},
            ),
            _make_review_payload(
                c3, 3, 1_800, now - timedelta(days=3), xp_earned=8, scheduled_days=0.5, elapsed_days=2.0,
                extra_fields={"state": "learning", "stability": 0.5, "reps": 1, "lapses": 0},
            ),
        ]

        for uid, batch in [(alice, alice_reviews), (bob, bob_reviews), (charlie, charlie_reviews)]:
            with as_authenticated(cur, uid):
                cur.execute("SELECT public.sync_push_reviews(%s::jsonb);", (json.dumps(batch),))
            conn.commit()

        # Fetch updated global_difficulty for active cards to compute exact weighted_mastery_score
        cur.execute(
            "SELECT id, global_difficulty FROM public.cards WHERE id = ANY(%s);",
            ([c1, c2, c3, c4_unvalidated],),
        )
        diffs = dict(cur.fetchall())

        with as_authenticated(cur, alice):
            cur.execute("SELECT * FROM public.get_deck_leaderboard(%s);", (deck_id,))
            rows = cur.fetchall()
            cols = [desc[0] for desc in cur.description]

        leaderboard = [dict(zip(cols, row)) for row in rows]
        assert [r["user_id"] for r in leaderboard] == [alice, bob, charlie]

        alice_row, bob_row, charlie_row = leaderboard

        # Alice assertions
        assert alice_row["username"].startswith("lb_alice_")
        assert alice_row["mastered_cards_count"] == 2
        assert alice_row["total_cards_reviewed"] == 3
        assert alice_row["weighted_mastery_score"] == pytest.approx(diffs[c1] + diffs[c2], abs=1e-6)
        assert alice_row["mature_retention_rate"] == pytest.approx(2.0 / 3.0, abs=1e-6)
        assert alice_row["overall_retention_rate"] == pytest.approx(3.0 / 4.0, abs=1e-6)
        assert alice_row["median_response_ms"] == pytest.approx(4000.0, abs=1e-6)
        assert alice_row["current_streak"] == 3
        assert alice_row["longest_streak"] == 3
        assert alice_row["contribution_score"] == 2  # c1 reviewed by bob, c2 reviewed by charlie
        assert alice_row["total_deck_xp"] == 85

        # Bob assertions
        assert bob_row["mastered_cards_count"] == 1
        assert bob_row["total_cards_reviewed"] == 1  # c5_flagged is not active
        assert bob_row["weighted_mastery_score"] == pytest.approx(diffs[c1], abs=1e-6)
        assert bob_row["mature_retention_rate"] == pytest.approx(1.0, abs=1e-6)
        assert bob_row["overall_retention_rate"] == pytest.approx(1.0, abs=1e-6)
        assert bob_row["median_response_ms"] == pytest.approx(4000.0, abs=1e-6)
        assert bob_row["current_streak"] == 1
        assert bob_row["longest_streak"] == 2
        assert bob_row["contribution_score"] == 1  # c3 reviewed by alice & charlie
        assert bob_row["total_deck_xp"] == 60

        # Charlie assertions
        assert charlie_row["mastered_cards_count"] == 0
        assert charlie_row["total_cards_reviewed"] == 2
        assert charlie_row["weighted_mastery_score"] == pytest.approx(0.0, abs=1e-6)
        assert charlie_row["mature_retention_rate"] is None
        assert charlie_row["overall_retention_rate"] == pytest.approx(1.0, abs=1e-6)
        assert charlie_row["median_response_ms"] == pytest.approx(1500.0, abs=1e-6)
        assert charlie_row["current_streak"] == 1
        assert charlie_row["longest_streak"] == 1
        assert charlie_row["contribution_score"] == 0
        assert charlie_row["total_deck_xp"] == 20


def test_global_leaderboard_metrics_include_every_profile_and_order_by_xp_then_mastery(
    sandbox: tuple[psycopg.Connection, list[uuid.UUID]],
) -> None:
    conn, created_users = sandbox
    with conn.cursor() as cur:
        alice = _seed_user(cur, "global_alice")
        bob = _seed_user(cur, "global_bob")
        empty = _seed_user(cur, "global_empty")
        created_users.extend([alice, bob, empty])
        cur.execute("UPDATE public.profiles SET total_xp = 500 WHERE id = %s;", (alice,))
        cur.execute("UPDATE public.profiles SET total_xp = 500 WHERE id = %s;", (bob,))

        deck_id = _seed_deck(cur, alice, "Global metrics", [alice, bob])
        card_id = _seed_card(cur, deck_id, alice, "Q", "A")
        now = datetime.now(timezone.utc)
        cur.execute(
            """
            INSERT INTO public.user_card_states (
              user_id, card_id, deck_id, state, stability, difficulty, reps,
              lapses, interval_days, last_reviewed_at
            ) VALUES (%s, %s, %s, 'review', 100, 4, 2, 0, 100, %s);
            """,
            (bob, card_id, deck_id, now),
        )
        cur.execute(
            """
            INSERT INTO public.review_logs (
              id, user_id, card_id, deck_id, rating, response_time_ms,
              combo_count, xp_earned, scheduled_days, elapsed_days, reviewed_at
            ) VALUES (%s, %s, %s, %s, 3, 25000, 1, 25, 30, 21, %s);
            """,
            (uuid.uuid4(), bob, card_id, deck_id, now),
        )
        cur.execute(
            "UPDATE public.deck_members SET current_streak = 4, longest_streak = 9 WHERE deck_id = %s AND user_id = %s;",
            (deck_id, bob),
        )
        conn.commit()

        with as_authenticated(cur, bob):
            cur.execute("SELECT * FROM public.get_global_leaderboard();")
            rows = cur.fetchall()
            columns = [desc[0] for desc in cur.description]
        leaderboard = [dict(zip(columns, row)) for row in rows]
        by_id = {row["user_id"]: row for row in leaderboard}

        assert set(by_id) >= {alice, bob, empty}
        assert [row["user_id"] for row in leaderboard].index(bob) < [
            row["user_id"] for row in leaderboard
        ].index(alice)
        assert by_id[bob]["mastered_cards_count"] == 1
        assert by_id[bob]["total_cards_reviewed"] == 1
        assert by_id[bob]["weighted_mastery_score"] > 0
        assert by_id[bob]["mature_retention_rate"] == pytest.approx(1.0)
        assert by_id[bob]["overall_retention_rate"] == pytest.approx(1.0)
        assert by_id[bob]["median_response_ms"] == pytest.approx(25000.0)
        assert by_id[bob]["current_streak"] == 4
        assert by_id[bob]["longest_streak"] == 9
        assert by_id[bob]["contribution_score"] == 0
        assert by_id[alice]["contribution_score"] == 1
        assert by_id[bob]["decks_count"] == 1
        assert by_id[empty]["total_cards_reviewed"] == 0
        assert by_id[empty]["overall_retention_rate"] is None
        assert by_id[empty]["decks_count"] == 0


def test_decks_catalog_includes_private_searches_and_join_is_idempotent(
    sandbox: tuple[psycopg.Connection, list[uuid.UUID]],
) -> None:
    conn, created_users = sandbox
    with conn.cursor() as cur:
        owner = _seed_user(cur, "catalog_owner")
        member = _seed_user(cur, "catalog_member")
        outsider = _seed_user(cur, "catalog_outsider")
        created_users.extend([owner, member, outsider])
        private_deck = _seed_deck(cur, owner, "Hidden Biology Catalog", [member], is_public=False)
        other_deck = _seed_deck(cur, owner, "Visible History", is_public=True)
        _seed_card(cur, private_deck, owner, "Bio", "Biology")
        _seed_card(cur, private_deck, owner, "Bio 2", "Biology")
        _seed_card(cur, other_deck, owner, "History", "History")
        conn.commit()

        with as_authenticated(cur, outsider):
            cur.execute("SELECT * FROM public.get_decks_catalog(%s);", ("bIoLoGy",))
            columns = [desc[0] for desc in cur.description]
            filtered = [dict(zip(columns, row)) for row in cur.fetchall()]
            assert len(filtered) == 1
            result = filtered[0]
            assert result["id"] == private_deck
            assert result["owner_id"] == owner
            assert result["member_count"] == 2
            assert result["card_count"] == 2
            assert result["is_member"] is False

            _expect_pg_raise(cur, "Unauthorized", "SELECT public.join_deck_from_catalog(%s);", (private_deck,))

        with as_authenticated(cur, member):
            cur.execute("SELECT * FROM public.get_decks_catalog(NULL);")
            columns = [desc[0] for desc in cur.description]
            catalog = [dict(zip(columns, row)) for row in cur.fetchall()]
            hidden = next(row for row in catalog if row["id"] == private_deck)
            assert hidden["is_member"] is True
            assert [row["id"] for row in catalog] == [private_deck, other_deck]

        with as_authenticated(cur, outsider):
            cur.execute("SELECT public.join_deck_from_catalog(%s);", (private_deck,))
            assert cur.fetchone()[0] is True
            cur.execute("SELECT public.join_deck_from_catalog(%s);", (private_deck,))
            assert cur.fetchone()[0] is True
            cur.execute(
                "SELECT role, count(*) OVER () FROM public.deck_members WHERE deck_id = %s AND user_id = %s;",
                (private_deck, outsider),
            )
            assert cur.fetchone() == ("member", 1)
