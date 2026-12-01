-- ============================================================================
-- SCHEMA.SQL — Anki Gamifié Collaboratif (PostgreSQL 15+ / Supabase)
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS "pgcrypto";

-- ----------------------------------------------------------------------------
-- 1. TABLES PRINCIPALES
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.profiles (
  id UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
  username TEXT UNIQUE NOT NULL CHECK (char_length(username) BETWEEN 2 AND 32),
  avatar_url TEXT,
  total_xp BIGINT NOT NULL DEFAULT 0 CHECK (total_xp >= 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.decks (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  title TEXT NOT NULL CHECK (char_length(title) BETWEEN 1 AND 120),
  description TEXT NOT NULL DEFAULT '',
  owner_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  invite_code TEXT UNIQUE NOT NULL DEFAULT encode(gen_random_bytes(6), 'hex'),
  is_public BOOLEAN NOT NULL DEFAULT FALSE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.deck_members (
  deck_id UUID NOT NULL REFERENCES public.decks(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  role TEXT NOT NULL CHECK (role IN ('owner', 'editor', 'member')) DEFAULT 'editor',
  daily_goal INT NOT NULL DEFAULT 20 CHECK (daily_goal BETWEEN 1 AND 500),
  current_streak INT NOT NULL DEFAULT 0 CHECK (current_streak >= 0),
  longest_streak INT NOT NULL DEFAULT 0 CHECK (longest_streak >= 0),
  last_studied_date DATE,
  joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (deck_id, user_id)
);

CREATE TABLE IF NOT EXISTS public.cards (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  deck_id UUID NOT NULL REFERENCES public.decks(id) ON DELETE CASCADE,
  author_id UUID REFERENCES public.profiles(id) ON DELETE SET NULL,
  anki_note_guid TEXT,
  card_type TEXT NOT NULL CHECK (card_type IN ('basic', 'cloze')) DEFAULT 'basic',
  -- Structure JSON attendue : {"text": "...", "html": "...", "media": ["<sha256>.mp3"]}
  front_json JSONB NOT NULL,
  back_json JSONB NOT NULL,
  tags TEXT[] NOT NULL DEFAULT '{}',
  -- Difficulté globale FSRS unifiée [1.0, 10.0], initialisée à 5.0 (prior bayésien w0 = 5.0)
  global_difficulty DOUBLE PRECISION NOT NULL DEFAULT 5.0 CHECK (global_difficulty BETWEEN 1.0 AND 10.0),
  total_reviews INT NOT NULL DEFAULT 0 CHECK (total_reviews >= 0),
  difficulty_sum DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (difficulty_sum >= 0.0),
  status TEXT NOT NULL CHECK (status IN ('active', 'flagged', 'archived')) DEFAULT 'active',
  flag_count INT NOT NULL DEFAULT 0 CHECK (flag_count >= 0),
  version INT NOT NULL DEFAULT 1 CHECK (version >= 1),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (deck_id, anki_note_guid)
);

CREATE TABLE IF NOT EXISTS public.card_flags (
  card_id UUID NOT NULL REFERENCES public.cards(id) ON DELETE CASCADE,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  reason TEXT NOT NULL CHECK (char_length(reason) BETWEEN 1 AND 300),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (card_id, user_id)
);

CREATE TABLE IF NOT EXISTS public.user_card_states (
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  card_id UUID NOT NULL REFERENCES public.cards(id) ON DELETE CASCADE,
  deck_id UUID NOT NULL REFERENCES public.decks(id) ON DELETE CASCADE,
  state TEXT NOT NULL CHECK (state IN ('new', 'learning', 'review', 'relearning')) DEFAULT 'new',
  stability DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (stability >= 0.0),
  difficulty DOUBLE PRECISION NOT NULL DEFAULT 5.0 CHECK (difficulty BETWEEN 1.0 AND 10.0),
  reps INT NOT NULL DEFAULT 0 CHECK (reps >= 0),
  lapses INT NOT NULL DEFAULT 0 CHECK (lapses >= 0),
  interval_days DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (interval_days >= 0.0),
  due_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  last_reviewed_at TIMESTAMPTZ,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  PRIMARY KEY (user_id, card_id)
);

-- Journal immuable des révisions (idempotent via id UUID généré côté client Android)
CREATE TABLE IF NOT EXISTS public.review_logs (
  id UUID PRIMARY KEY,
  user_id UUID NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  card_id UUID NOT NULL REFERENCES public.cards(id) ON DELETE CASCADE,
  deck_id UUID NOT NULL REFERENCES public.decks(id) ON DELETE CASCADE,
  -- 1 = Again, 2 = Hard, 3 = Good, 4 = Easy
  rating SMALLINT NOT NULL CHECK (rating BETWEEN 1 AND 4),
  response_time_ms INT NOT NULL CHECK (response_time_ms >= 0),
  combo_count INT NOT NULL DEFAULT 0 CHECK (combo_count >= 0),
  xp_earned INT NOT NULL DEFAULT 0 CHECK (xp_earned >= 0),
  scheduled_days DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (scheduled_days >= 0.0),
  elapsed_days DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (elapsed_days >= 0.0),
  reviewed_at TIMESTAMPTZ NOT NULL,
  synced_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- ----------------------------------------------------------------------------
-- 2. INDEX DE PERFORMANCE
-- ----------------------------------------------------------------------------

CREATE INDEX IF NOT EXISTS idx_cards_deck_updated ON public.cards (deck_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_ucs_user_deck_due ON public.user_card_states (user_id, deck_id, due_at);
CREATE INDEX IF NOT EXISTS idx_ucs_deck_user ON public.user_card_states (deck_id, user_id);
CREATE INDEX IF NOT EXISTS idx_revlog_deck_user_time ON public.review_logs (deck_id, user_id, reviewed_at DESC);
CREATE INDEX IF NOT EXISTS idx_revlog_card ON public.review_logs (card_id);

-- ----------------------------------------------------------------------------
-- 3. TRIGGERS : TIMESTAMPS, DIFFICULTÉ GLOBALE D_global, XP & STREAKS
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
  NEW.updated_at = NOW();
  RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_profiles_updated_at ON public.profiles;
CREATE TRIGGER trg_profiles_updated_at
  BEFORE UPDATE ON public.profiles
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

DROP TRIGGER IF EXISTS trg_decks_updated_at ON public.decks;
CREATE TRIGGER trg_decks_updated_at
  BEFORE UPDATE ON public.decks
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

DROP TRIGGER IF EXISTS trg_cards_updated_at ON public.cards;
CREATE TRIGGER trg_cards_updated_at
  BEFORE UPDATE ON public.cards
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

DROP TRIGGER IF EXISTS trg_ucs_updated_at ON public.user_card_states;
CREATE TRIGGER trg_ucs_updated_at
  BEFORE UPDATE ON public.user_card_states
  FOR EACH ROW EXECUTE FUNCTION public.set_updated_at();

-- Recalcule D_global en O(1) avec lissage bayésien (prior D0 = 5.0, poids w0 = 5.0)
-- Signal empirique d_obs : Again=8.5, Hard=6.5, Good=4.5, Easy=2.0
CREATE OR REPLACE FUNCTION public.on_review_log_inserted()
RETURNS TRIGGER AS $$
DECLARE
  v_obs_diff DOUBLE PRECISION;
  v_study_date DATE;
BEGIN
  v_obs_diff := CASE NEW.rating
    WHEN 1 THEN 8.5
    WHEN 2 THEN 6.5
    WHEN 3 THEN 4.5
    WHEN 4 THEN 2.0
  END;

  UPDATE public.cards
  SET
    total_reviews = total_reviews + 1,
    difficulty_sum = difficulty_sum + v_obs_diff,
    global_difficulty = LEAST(
      10.0,
      GREATEST(1.0, (25.0 + difficulty_sum + v_obs_diff) / (5.0 + total_reviews + 1))
    ),
    updated_at = NOW()
  WHERE id = NEW.card_id;

  UPDATE public.profiles
  SET total_xp = total_xp + NEW.xp_earned
  WHERE id = NEW.user_id;

  v_study_date := (NEW.reviewed_at AT TIME ZONE 'UTC')::DATE;

  UPDATE public.deck_members
  SET
    current_streak = CASE
      WHEN last_studied_date IS NULL THEN 1
      WHEN last_studied_date = v_study_date THEN current_streak
      WHEN last_studied_date = v_study_date - INTERVAL '1 day' THEN current_streak + 1
      ELSE 1
    END,
    longest_streak = GREATEST(
      longest_streak,
      CASE
        WHEN last_studied_date IS NULL THEN 1
        WHEN last_studied_date = v_study_date THEN current_streak
        WHEN last_studied_date = v_study_date - INTERVAL '1 day' THEN current_streak + 1
        ELSE 1
      END
    ),
    last_studied_date = GREATEST(COALESCE(last_studied_date, v_study_date), v_study_date)
  WHERE deck_id = NEW.deck_id AND user_id = NEW.user_id;

  RETURN NEW;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

DROP TRIGGER IF EXISTS trg_review_log_inserted ON public.review_logs;
CREATE TRIGGER trg_review_log_inserted
  AFTER INSERT ON public.review_logs
  FOR EACH ROW EXECUTE FUNCTION public.on_review_log_inserted();

-- Signalement collaboratif (masque automatiquement la carte à 3 signalements distincts)
CREATE OR REPLACE FUNCTION public.on_card_flagged()
RETURNS TRIGGER AS $$
BEGIN
  UPDATE public.cards
  SET
    flag_count = flag_count + 1,
    status = CASE WHEN flag_count + 1 >= 3 THEN 'flagged' ELSE status END,
    updated_at = NOW()
  WHERE id = NEW.card_id;
  RETURN NEW;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

DROP TRIGGER IF EXISTS trg_card_flagged ON public.card_flags;
CREATE TRIGGER trg_card_flagged
  AFTER INSERT ON public.card_flags
  FOR EACH ROW EXECUTE FUNCTION public.on_card_flagged();

-- ----------------------------------------------------------------------------
-- 4. FONCTIONS RPC : DELTA SYNC & LEADERBOARD MULTI-STATS
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.sync_delta(
  p_deck_id UUID,
  p_since TIMESTAMPTZ,
  p_reviews JSONB DEFAULT '[]'::JSONB,
  p_states JSONB DEFAULT '[]'::JSONB
)
RETURNS JSONB AS $$
DECLARE
  v_user_id UUID := auth.uid();
  v_server_time TIMESTAMPTZ := NOW();
  v_updated_cards JSONB;
  v_updated_states JSONB;
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.deck_members WHERE deck_id = p_deck_id AND user_id = v_user_id
  ) THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', p_deck_id;
  END IF;

  -- 1. Insertion idempotente des review_logs
  INSERT INTO public.review_logs (
    id, user_id, card_id, deck_id, rating, response_time_ms,
    combo_count, xp_earned, scheduled_days, elapsed_days, reviewed_at
  )
  SELECT
    (r->>'id')::UUID,
    v_user_id,
    (r->>'card_id')::UUID,
    p_deck_id,
    (r->>'rating')::SMALLINT,
    (r->>'response_time_ms')::INT,
    COALESCE((r->>'combo_count')::INT, 0),
    COALESCE((r->>'xp_earned')::INT, 0),
    COALESCE((r->>'scheduled_days')::DOUBLE PRECISION, 0.0),
    COALESCE((r->>'elapsed_days')::DOUBLE PRECISION, 0.0),
    (r->>'reviewed_at')::TIMESTAMPTZ
  FROM jsonb_array_elements(p_reviews) AS r
  ON CONFLICT (id) DO NOTHING;

  -- 2. Upsert Last-Write-Wins des user_card_states
  INSERT INTO public.user_card_states (
    user_id, card_id, deck_id, state, stability, difficulty,
    reps, lapses, interval_days, due_at, last_reviewed_at, updated_at
  )
  SELECT
    v_user_id,
    (s->>'card_id')::UUID,
    p_deck_id,
    s->>'state',
    (s->>'stability')::DOUBLE PRECISION,
    (s->>'difficulty')::DOUBLE PRECISION,
    (s->>'reps')::INT,
    (s->>'lapses')::INT,
    (s->>'interval_days')::DOUBLE PRECISION,
    (s->>'due_at')::TIMESTAMPTZ,
    NULLIF(s->>'last_reviewed_at', '')::TIMESTAMPTZ,
    COALESCE((s->>'updated_at')::TIMESTAMPTZ, v_server_time)
  FROM jsonb_array_elements(p_states) AS s
  ON CONFLICT (user_id, card_id) DO UPDATE SET
    state = EXCLUDED.state,
    stability = EXCLUDED.stability,
    difficulty = EXCLUDED.difficulty,
    reps = EXCLUDED.reps,
    lapses = EXCLUDED.lapses,
    interval_days = EXCLUDED.interval_days,
    due_at = EXCLUDED.due_at,
    last_reviewed_at = EXCLUDED.last_reviewed_at,
    updated_at = EXCLUDED.updated_at
  WHERE EXCLUDED.updated_at > public.user_card_states.updated_at;

  -- 3. Pull des cartes modifiées ou ajoutées depuis p_since (inclut les nouvelles D_global)
  SELECT COALESCE(jsonb_agg(row_to_json(c)), '[]'::JSONB)
  INTO v_updated_cards
  FROM (
    SELECT
      id, deck_id, author_id, anki_note_guid, card_type,
      front_json, back_json, tags, global_difficulty,
      total_reviews, status, version, created_at, updated_at
    FROM public.cards
    WHERE deck_id = p_deck_id AND updated_at > p_since
  ) c;

  -- 4. Pull des états FSRS modifiés sur un autre appareil depuis p_since
  SELECT COALESCE(jsonb_agg(row_to_json(u)), '[]'::JSONB)
  INTO v_updated_states
  FROM (
    SELECT
      user_id, card_id, deck_id, state, stability, difficulty,
      reps, lapses, interval_days, due_at, last_reviewed_at, updated_at
    FROM public.user_card_states
    WHERE deck_id = p_deck_id AND user_id = v_user_id AND updated_at > p_since
  ) u;

  RETURN jsonb_build_object(
    'server_time', v_server_time,
    'cards', v_updated_cards,
    'user_card_states', v_updated_states
  );
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

CREATE OR REPLACE FUNCTION public.get_deck_leaderboard(p_deck_id UUID)
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  total_deck_xp BIGINT
) AS $$
BEGIN
  RETURN QUERY
  WITH active_cards AS (
    SELECT id, author_id, global_difficulty
    FROM public.cards
    WHERE deck_id = p_deck_id AND status = 'active'
  ),
  mastery AS (
    SELECT
      ucs.user_id,
      COUNT(*) FILTER (WHERE ucs.reps > 0) AS reviewed_count,
      COUNT(*) FILTER (
        WHERE ucs.reps > 0
          AND ucs.stability > 0
          AND ucs.last_reviewed_at IS NOT NULL
          AND POWER(
            1.0 + (19.0 / 81.0) * (
              GREATEST(0.0, EXTRACT(EPOCH FROM (NOW() - ucs.last_reviewed_at)) / 86400.0)
              / ucs.stability
            ),
            -0.5
          ) >= 0.90
      ) AS mastered_count,
      COALESCE(SUM(ac.global_difficulty) FILTER (
        WHERE ucs.reps > 0
          AND ucs.stability > 0
          AND ucs.last_reviewed_at IS NOT NULL
          AND POWER(
            1.0 + (19.0 / 81.0) * (
              GREATEST(0.0, EXTRACT(EPOCH FROM (NOW() - ucs.last_reviewed_at)) / 86400.0)
              / ucs.stability
            ),
            -0.5
          ) >= 0.90
      ), 0.0) AS weighted_score
    FROM public.user_card_states ucs
    JOIN active_cards ac ON ac.id = ucs.card_id
    WHERE ucs.deck_id = p_deck_id
    GROUP BY ucs.user_id
  ),
  rev_stats AS (
    SELECT
      rl.user_id,
      COALESCE(SUM(rl.xp_earned), 0)::BIGINT AS deck_xp,
      PERCENTILE_CONT(0.5) WITHIN GROUP (
        ORDER BY LEAST(rl.response_time_ms, 20000)
      ) AS med_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0)::DOUBLE PRECISION
        )
      END AS retention
    FROM public.review_logs rl
    WHERE rl.deck_id = p_deck_id
    GROUP BY rl.user_id
  ),
  contrib AS (
    SELECT
      ac.author_id AS user_id,
      COUNT(DISTINCT ac.id)::BIGINT AS validated_cards
    FROM active_cards ac
    JOIN public.review_logs rl ON rl.card_id = ac.id AND rl.user_id <> ac.author_id
    WHERE ac.author_id IS NOT NULL
    GROUP BY ac.author_id
  )
  SELECT
    dm.user_id,
    p.username,
    p.avatar_url,
    COALESCE(m.weighted_score, 0.0) AS weighted_mastery_score,
    COALESCE(m.mastered_count, 0)::BIGINT AS mastered_cards_count,
    COALESCE(m.reviewed_count, 0)::BIGINT AS total_cards_reviewed,
    rs.retention AS mature_retention_rate,
    COALESCE(rs.med_ms, 0.0) AS median_response_ms,
    dm.current_streak,
    dm.longest_streak,
    COALESCE(c.validated_cards, 0)::BIGINT AS contribution_score,
    COALESCE(rs.deck_xp, 0)::BIGINT AS total_deck_xp
  FROM public.deck_members dm
  JOIN public.profiles p ON p.id = dm.user_id
  LEFT JOIN mastery m ON m.user_id = dm.user_id
  LEFT JOIN rev_stats rs ON rs.user_id = dm.user_id
  LEFT JOIN contrib c ON c.user_id = dm.user_id
  WHERE dm.deck_id = p_deck_id
  ORDER BY weighted_mastery_score DESC, total_deck_xp DESC;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER;

-- ----------------------------------------------------------------------------
-- 5. ROW LEVEL SECURITY (RLS)
-- ----------------------------------------------------------------------------

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.decks ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.deck_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.cards ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.card_flags ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_card_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.review_logs ENABLE ROW LEVEL SECURITY;

CREATE POLICY "Profiles visibles par utilisateurs authentifiés"
  ON public.profiles FOR SELECT TO authenticated USING (true);
CREATE POLICY "Modification de son propre profil"
  ON public.profiles FOR ALL TO authenticated USING (auth.uid() = id) WITH CHECK (auth.uid() = id);

CREATE POLICY "Decks visibles par membres ou publics"
  ON public.decks FOR SELECT TO authenticated
  USING (is_public = true OR EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = id AND dm.user_id = auth.uid()
  ));
CREATE POLICY "Création de deck"
  ON public.decks FOR INSERT TO authenticated WITH CHECK (auth.uid() = owner_id);
CREATE POLICY "Modification de deck par owner"
  ON public.decks FOR UPDATE TO authenticated USING (auth.uid() = owner_id);

CREATE POLICY "Membres visibles par membres du deck"
  ON public.deck_members FOR SELECT TO authenticated
  USING (EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = deck_id AND dm.user_id = auth.uid()
  ));
CREATE POLICY "Rejoindre ou quitter un deck"
  ON public.deck_members FOR ALL TO authenticated USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE POLICY "Cartes visibles par membres du deck"
  ON public.cards FOR SELECT TO authenticated
  USING (EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = deck_id AND dm.user_id = auth.uid()
  ));
CREATE POLICY "Ajout collaboratif de cartes par éditeurs/owners"
  ON public.cards FOR INSERT TO authenticated
  WITH CHECK (EXISTS (
    SELECT 1 FROM public.deck_members dm
    WHERE dm.deck_id = deck_id AND dm.user_id = auth.uid() AND dm.role IN ('owner', 'editor')
  ));
CREATE POLICY "Modification de carte par auteur ou owner"
  ON public.cards FOR UPDATE TO authenticated
  USING (author_id = auth.uid() OR EXISTS (
    SELECT 1 FROM public.decks d WHERE d.id = deck_id AND d.owner_id = auth.uid()
  ));

CREATE POLICY "Signalement par membres"
  ON public.card_flags FOR INSERT TO authenticated WITH CHECK (auth.uid() = user_id);

CREATE POLICY "États FSRS privés par utilisateur"
  ON public.user_card_states FOR ALL TO authenticated
  USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

CREATE POLICY "Logs privés par utilisateur"
  ON public.review_logs FOR ALL TO authenticated
  USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);