-- Canonical database schema: concatenated in deployment order from backend/supabase/migrations.
-- Keep this file synchronized with those migration files.

-- Source: backend/supabase/migrations/20261201000000_initial_schema.sql
-- ============================================================================
-- 0001_initial_schema.sql — Schéma initial Anki Gamifié Collaboratif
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
  card_type TEXT NOT NULL CHECK (card_type IN ('basic', 'cloze', 'multiple', 'audio', 'drawing')) DEFAULT 'basic',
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
-- 2. INDEX DE PERFORMANCE (deck_id, updated_at, due_at)
-- ----------------------------------------------------------------------------

CREATE INDEX IF NOT EXISTS idx_cards_deck_updated ON public.cards (deck_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_ucs_user_deck_due ON public.user_card_states (user_id, deck_id, due_at);
CREATE INDEX IF NOT EXISTS idx_ucs_deck_user ON public.user_card_states (deck_id, user_id);
CREATE INDEX IF NOT EXISTS idx_ucs_deck_updated ON public.user_card_states (deck_id, updated_at);
CREATE INDEX IF NOT EXISTS idx_revlog_deck_user_time ON public.review_logs (deck_id, user_id, reviewed_at DESC);
CREATE INDEX IF NOT EXISTS idx_revlog_card ON public.review_logs (card_id);

-- ----------------------------------------------------------------------------
-- 3. TRIGGERS : TIMESTAMPS & SIGNALEMENT COLLABORATIF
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
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

DROP TRIGGER IF EXISTS trg_card_flagged ON public.card_flags;
CREATE TRIGGER trg_card_flagged
  AFTER INSERT ON public.card_flags
  FOR EACH ROW EXECUTE FUNCTION public.on_card_flagged();

-- ----------------------------------------------------------------------------
-- 4. HELPERS RLS & ROW LEVEL SECURITY (RLS)
-- ----------------------------------------------------------------------------

-- Helpers SECURITY DEFINER pour éviter la récursion infinie dans les politiques RLS
CREATE OR REPLACE FUNCTION public.is_deck_member(
  p_deck_id UUID,
  p_user_id UUID DEFAULT auth.uid()
)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT EXISTS (
    SELECT 1
    FROM public.deck_members dm
    WHERE dm.deck_id = p_deck_id AND dm.user_id = p_user_id
  );
$$;

CREATE OR REPLACE FUNCTION public.is_deck_editor(
  p_deck_id UUID,
  p_user_id UUID DEFAULT auth.uid()
)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
  SELECT EXISTS (
    SELECT 1
    FROM public.deck_members dm
    WHERE dm.deck_id = p_deck_id
      AND dm.user_id = p_user_id
      AND dm.role IN ('owner', 'editor')
  );
$$;

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.decks ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.deck_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.cards ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.card_flags ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_card_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.review_logs ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Profiles visibles par utilisateurs authentifiés" ON public.profiles;
CREATE POLICY "Profiles visibles par utilisateurs authentifiés"
  ON public.profiles FOR SELECT TO authenticated USING (true);

DROP POLICY IF EXISTS "Modification de son propre profil" ON public.profiles;
CREATE POLICY "Modification de son propre profil"
  ON public.profiles FOR ALL TO authenticated
  USING (auth.uid() = id) WITH CHECK (auth.uid() = id);

DROP POLICY IF EXISTS "Decks visibles par membres ou publics" ON public.decks;
CREATE POLICY "Decks visibles par membres ou publics"
  ON public.decks FOR SELECT TO authenticated
  USING (is_public = true OR owner_id = auth.uid() OR public.is_deck_member(id, auth.uid()));

DROP POLICY IF EXISTS "Création de deck" ON public.decks;
CREATE POLICY "Création de deck"
  ON public.decks FOR INSERT TO authenticated WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS "Modification de deck par owner" ON public.decks;
CREATE POLICY "Modification de deck par owner"
  ON public.decks FOR UPDATE TO authenticated
  USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS "Suppression de deck par owner" ON public.decks;
CREATE POLICY "Suppression de deck par owner"
  ON public.decks FOR DELETE TO authenticated
  USING (auth.uid() = owner_id);

DROP POLICY IF EXISTS "Membres visibles par membres du deck" ON public.deck_members;
CREATE POLICY "Membres visibles par membres du deck"
  ON public.deck_members FOR SELECT TO authenticated
  USING (public.is_deck_member(deck_id, auth.uid()));

DROP POLICY IF EXISTS "Rejoindre ou quitter un deck" ON public.deck_members;
CREATE POLICY "Rejoindre ou quitter un deck"
  ON public.deck_members FOR ALL TO authenticated
  USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Cartes visibles par membres du deck" ON public.cards;
CREATE POLICY "Cartes visibles par membres du deck"
  ON public.cards FOR SELECT TO authenticated
  USING (public.is_deck_member(deck_id, auth.uid()));

DROP POLICY IF EXISTS "Ajout collaboratif de cartes par éditeurs/owners" ON public.cards;
CREATE POLICY "Ajout collaboratif de cartes par éditeurs/owners"
  ON public.cards FOR INSERT TO authenticated
  WITH CHECK (public.is_deck_editor(deck_id, auth.uid()));

DROP POLICY IF EXISTS "Modification de carte par auteur ou owner" ON public.cards;
CREATE POLICY "Modification de carte par auteur ou owner"
  ON public.cards FOR UPDATE TO authenticated
  USING (
    author_id = auth.uid()
    OR EXISTS (SELECT 1 FROM public.decks d WHERE d.id = cards.deck_id AND d.owner_id = auth.uid())
  );

DROP POLICY IF EXISTS "Signalement par membres" ON public.card_flags;
CREATE POLICY "Signalement par membres"
  ON public.card_flags FOR INSERT TO authenticated WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Signalements visibles par auteur" ON public.card_flags;
CREATE POLICY "Signalements visibles par auteur"
  ON public.card_flags FOR SELECT TO authenticated USING (auth.uid() = user_id);

DROP POLICY IF EXISTS "États FSRS privés par utilisateur" ON public.user_card_states;
CREATE POLICY "États FSRS privés par utilisateur"
  ON public.user_card_states FOR ALL TO authenticated
  USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Logs privés par utilisateur" ON public.review_logs;
CREATE POLICY "Logs privés par utilisateur"
  ON public.review_logs FOR ALL TO authenticated
  USING (auth.uid() = user_id) WITH CHECK (auth.uid() = user_id);

-- Droits d'accès PostgREST pour les rôles Supabase (protégés par RLS ci-dessus)
GRANT USAGE ON SCHEMA public TO authenticated, service_role;
GRANT SELECT, INSERT, UPDATE, DELETE ON
  public.profiles,
  public.decks,
  public.deck_members,
  public.cards,
  public.card_flags,
  public.user_card_states,
  public.review_logs
TO authenticated, service_role;

-- ----------------------------------------------------------------------------
-- 5. BUCKET SUPABASE STORAGE : card-media
-- ----------------------------------------------------------------------------

INSERT INTO storage.buckets (id, name, public)
VALUES ('card-media', 'card-media', true)
ON CONFLICT (id) DO NOTHING;

DROP POLICY IF EXISTS "Lecture publique card-media" ON storage.objects;
CREATE POLICY "Lecture publique card-media"
  ON storage.objects FOR SELECT TO public
  USING (bucket_id = 'card-media');

DROP POLICY IF EXISTS "Upload authentifié card-media" ON storage.objects;
CREATE POLICY "Upload authentifié card-media"
  ON storage.objects FOR INSERT TO authenticated
  WITH CHECK (bucket_id = 'card-media');


-- Source: backend/supabase/migrations/20261201000001_global_difficulty_trigger.sql
-- ============================================================================
-- 0002_global_difficulty_trigger.sql — Calcul bayésien de D_global sur review_logs
-- ============================================================================

-- Convertit rating (1=Again, 2=Hard, 3=Good, 4=Easy) et response_time_ms
-- (plafonné à 20 000 ms) en score empirique sur [1.0, 10.0], puis met à jour
-- cards.global_difficulty via moyenne pondérée lissée (prior bayésien D0=5.0, w0=5.0).
CREATE OR REPLACE FUNCTION public.update_card_global_difficulty()
RETURNS TRIGGER AS $$
DECLARE
  v_capped_ms INT;
  v_time_ratio DOUBLE PRECISION;
  v_obs_diff DOUBLE PRECISION;
BEGIN
  v_capped_ms := LEAST(GREATEST(NEW.response_time_ms, 0), 20000);
  v_time_ratio := v_capped_ms::DOUBLE PRECISION / 20000.0;

  v_obs_diff := CASE NEW.rating
    WHEN 1 THEN 8.8 + (1.2 * v_time_ratio)
    WHEN 2 THEN 6.2 + (1.3 * v_time_ratio)
    WHEN 3 THEN 3.8 + (1.4 * v_time_ratio)
    WHEN 4 THEN 1.0 + (1.5 * v_time_ratio)
  END;

  v_obs_diff := LEAST(10.0, GREATEST(1.0, v_obs_diff));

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

  RETURN NEW;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

DROP TRIGGER IF EXISTS trg_review_log_inserted ON public.review_logs;
DROP TRIGGER IF EXISTS trg_review_log_update_difficulty ON public.review_logs;

CREATE TRIGGER trg_review_log_update_difficulty
  AFTER INSERT ON public.review_logs
  FOR EACH ROW EXECUTE FUNCTION public.update_card_global_difficulty();


-- Source: backend/supabase/migrations/20261201000002_rpc_sync_and_leaderboard.sql
-- ============================================================================
-- 0003_rpc_sync_and_leaderboard.sql — RPCs sécurisées Sync Delta & Leaderboard
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. sync_push_reviews(p_reviews JSONB)
--    - Vérifie auth.uid() et l'appartenance aux decks des cartes soumises
--    - Insertion idempotente via ON CONFLICT (id) DO NOTHING
--    - Met à jour user_card_states, streaks quotidiens (deck_members) et total_xp
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.sync_push_reviews(
  p_reviews JSONB DEFAULT '[]'::JSONB
)
RETURNS JSONB AS $$
DECLARE
  v_user_id UUID := auth.uid();
  v_server_time TIMESTAMPTZ := NOW();
  v_inserted_count INT := 0;
  v_total_xp_delta BIGINT := 0;
  v_missing_card TEXT;
  v_forbidden_deck UUID;
  v_rec RECORD;
  v_study_date DATE;
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF p_reviews IS NULL OR jsonb_typeof(p_reviews) <> 'array' THEN
    RAISE EXCEPTION 'Invalid payload: p_reviews must be a JSON array';
  END IF;

  IF jsonb_array_length(p_reviews) = 0 THEN
    RETURN jsonb_build_object(
      'server_time', v_server_time,
      'inserted_count', 0,
      'skipped_count', 0,
      'xp_credited', 0
    );
  END IF;

  -- Vérifier l'existence des cartes et la cohérence éventuelle du deck_id
  SELECT r->>'card_id'
  INTO v_missing_card
  FROM jsonb_array_elements(p_reviews) AS r
  LEFT JOIN public.cards c ON c.id = (r->>'card_id')::UUID
  WHERE c.id IS NULL
     OR (NULLIF(r->>'deck_id', '') IS NOT NULL AND (r->>'deck_id')::UUID <> c.deck_id)
  LIMIT 1;

  IF v_missing_card IS NOT NULL THEN
    RAISE EXCEPTION 'Invalid card_id or deck mismatch for card %', v_missing_card;
  END IF;

  -- Vérifier l'appartenance de l'utilisateur à chaque deck concerné
  SELECT DISTINCT c.deck_id
  INTO v_forbidden_deck
  FROM jsonb_array_elements(p_reviews) AS r
  JOIN public.cards c ON c.id = (r->>'card_id')::UUID
  WHERE NOT EXISTS (
    SELECT 1
    FROM public.deck_members dm
    WHERE dm.deck_id = c.deck_id AND dm.user_id = v_user_id
  )
  LIMIT 1;

  IF v_forbidden_deck IS NOT NULL THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', v_forbidden_deck;
  END IF;

  -- Insertion idempotente des review_logs, puis mise à jour états FSRS, streaks & XP
  -- uniquement pour les lignes nouvellement insérées (non dupliquées).
  FOR v_rec IN
    WITH raw_reviews AS (
      SELECT DISTINCT ON ((r->>'id')::UUID)
        (r->>'id')::UUID AS id,
        (r->>'card_id')::UUID AS card_id,
        c.deck_id AS deck_id,
        c.global_difficulty AS card_global_difficulty,
        (r->>'rating')::SMALLINT AS rating,
        (r->>'response_time_ms')::INT AS response_time_ms,
        COALESCE((r->>'combo_count')::INT, 0) AS combo_count,
        COALESCE((r->>'xp_earned')::INT, 0) AS xp_earned,
        COALESCE((r->>'scheduled_days')::DOUBLE PRECISION, 0.0) AS scheduled_days,
        COALESCE((r->>'elapsed_days')::DOUBLE PRECISION, 0.0) AS elapsed_days,
        (r->>'reviewed_at')::TIMESTAMPTZ AS reviewed_at,
        COALESCE(r->>'state', r->'user_card_state'->>'state') AS state_override,
        COALESCE(
          (r->>'stability')::DOUBLE PRECISION,
          (r->'user_card_state'->>'stability')::DOUBLE PRECISION
        ) AS stability_override,
        COALESCE(
          (r->>'difficulty')::DOUBLE PRECISION,
          (r->'user_card_state'->>'difficulty')::DOUBLE PRECISION
        ) AS difficulty_override,
        COALESCE(
          (r->>'reps')::INT,
          (r->'user_card_state'->>'reps')::INT
        ) AS reps_override,
        COALESCE(
          (r->>'lapses')::INT,
          (r->'user_card_state'->>'lapses')::INT
        ) AS lapses_override,
        COALESCE(
          (r->>'interval_days')::DOUBLE PRECISION,
          (r->'user_card_state'->>'interval_days')::DOUBLE PRECISION
        ) AS interval_override,
        COALESCE(
          NULLIF(r->>'due_at', '')::TIMESTAMPTZ,
          NULLIF(r->'user_card_state'->>'due_at', '')::TIMESTAMPTZ
        ) AS due_at_override,
        COALESCE(
          NULLIF(r->>'updated_at', '')::TIMESTAMPTZ,
          NULLIF(r->'user_card_state'->>'updated_at', '')::TIMESTAMPTZ
        ) AS updated_at_override
      FROM jsonb_array_elements(p_reviews) WITH ORDINALITY AS t(r, ord)
      JOIN public.cards c ON c.id = (r->>'card_id')::UUID
      ORDER BY (r->>'id')::UUID, ord ASC
    ),
    inserted AS (
      INSERT INTO public.review_logs (
        id, user_id, card_id, deck_id, rating, response_time_ms,
        combo_count, xp_earned, scheduled_days, elapsed_days, reviewed_at
      )
      SELECT
        id, v_user_id, card_id, deck_id, rating, response_time_ms,
        combo_count, xp_earned, scheduled_days, elapsed_days, reviewed_at
      FROM raw_reviews
      ORDER BY reviewed_at ASC
      ON CONFLICT (id) DO NOTHING
      RETURNING id, card_id, deck_id, rating, xp_earned, scheduled_days, reviewed_at
    )
    SELECT
      i.id,
      i.card_id,
      i.deck_id,
      i.rating,
      i.xp_earned,
      i.scheduled_days,
      i.reviewed_at,
      rr.card_global_difficulty,
      rr.state_override,
      rr.stability_override,
      rr.difficulty_override,
      rr.reps_override,
      rr.lapses_override,
      rr.interval_override,
      rr.due_at_override,
      rr.updated_at_override
    FROM inserted i
    JOIN raw_reviews rr ON rr.id = i.id
    ORDER BY i.reviewed_at ASC, i.id ASC
  LOOP
    v_inserted_count := v_inserted_count + 1;
    v_total_xp_delta := v_total_xp_delta + v_rec.xp_earned;

    -- Mise à jour de user_card_states (Last-Write-Wins si états explicites fournis,
    -- sinon mise à jour FSRS cohérente dérivée du log)
    INSERT INTO public.user_card_states (
      user_id, card_id, deck_id, state, stability, difficulty,
      reps, lapses, interval_days, due_at, last_reviewed_at, updated_at
    )
    VALUES (
      v_user_id,
      v_rec.card_id,
      v_rec.deck_id,
      COALESCE(
        v_rec.state_override,
        CASE
          WHEN v_rec.rating = 1 THEN 'learning'
          WHEN v_rec.scheduled_days >= 1.0 THEN 'review'
          ELSE 'learning'
        END
      ),
      COALESCE(v_rec.stability_override, GREATEST(0.1, v_rec.scheduled_days)),
      LEAST(10.0, GREATEST(1.0, COALESCE(v_rec.difficulty_override, v_rec.card_global_difficulty))),
      COALESCE(v_rec.reps_override, 1),
      COALESCE(v_rec.lapses_override, CASE WHEN v_rec.rating = 1 THEN 1 ELSE 0 END),
      COALESCE(v_rec.interval_override, v_rec.scheduled_days),
      COALESCE(v_rec.due_at_override, v_rec.reviewed_at + (v_rec.scheduled_days * INTERVAL '1 day')),
      v_rec.reviewed_at,
      COALESCE(v_rec.updated_at_override, v_rec.reviewed_at)
    )
    ON CONFLICT (user_id, card_id) DO UPDATE SET
      state = COALESCE(
        v_rec.state_override,
        CASE
          WHEN v_rec.rating = 1 THEN 'relearning'
          WHEN v_rec.scheduled_days >= 1.0 THEN 'review'
          ELSE 'learning'
        END
      ),
      stability = COALESCE(v_rec.stability_override, GREATEST(0.1, v_rec.scheduled_days)),
      difficulty = LEAST(
        10.0,
        GREATEST(1.0, COALESCE(v_rec.difficulty_override, public.user_card_states.difficulty))
      ),
      reps = COALESCE(v_rec.reps_override, public.user_card_states.reps + 1),
      lapses = COALESCE(
        v_rec.lapses_override,
        public.user_card_states.lapses + CASE WHEN v_rec.rating = 1 THEN 1 ELSE 0 END
      ),
      interval_days = COALESCE(v_rec.interval_override, v_rec.scheduled_days),
      due_at = COALESCE(
        v_rec.due_at_override,
        v_rec.reviewed_at + (v_rec.scheduled_days * INTERVAL '1 day')
      ),
      last_reviewed_at = GREATEST(
        COALESCE(public.user_card_states.last_reviewed_at, v_rec.reviewed_at),
        v_rec.reviewed_at
      ),
      updated_at = COALESCE(v_rec.updated_at_override, v_rec.reviewed_at)
    WHERE public.user_card_states.last_reviewed_at IS NULL
       OR v_rec.reviewed_at >= public.user_card_states.last_reviewed_at;

    -- Calcul des streaks quotidiens dans deck_members (en UTC)
    v_study_date := (v_rec.reviewed_at AT TIME ZONE 'UTC')::DATE;

    UPDATE public.deck_members
    SET
      current_streak = CASE
        WHEN last_studied_date IS NULL THEN 1
        WHEN v_study_date < last_studied_date THEN current_streak
        WHEN last_studied_date = v_study_date THEN current_streak
        WHEN last_studied_date = v_study_date - 1 THEN current_streak + 1
        ELSE 1
      END,
      longest_streak = GREATEST(
        longest_streak,
        CASE
          WHEN last_studied_date IS NULL THEN 1
          WHEN v_study_date < last_studied_date THEN current_streak
          WHEN last_studied_date = v_study_date THEN current_streak
          WHEN last_studied_date = v_study_date - 1 THEN current_streak + 1
          ELSE 1
        END
      ),
      last_studied_date = GREATEST(COALESCE(last_studied_date, v_study_date), v_study_date)
    WHERE deck_id = v_rec.deck_id AND user_id = v_user_id;
  END LOOP;

  -- Crédit de total_xp sur profiles
  IF v_total_xp_delta > 0 THEN
    UPDATE public.profiles
    SET total_xp = total_xp + v_total_xp_delta
    WHERE id = v_user_id;
  END IF;

  RETURN jsonb_build_object(
    'server_time', v_server_time,
    'inserted_count', v_inserted_count,
    'skipped_count', jsonb_array_length(p_reviews) - v_inserted_count,
    'xp_credited', v_total_xp_delta
  );
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

-- ----------------------------------------------------------------------------
-- 2. sync_pull_delta(p_deck_id UUID, p_since TIMESTAMPTZ)
--    - Vérifie auth.uid() et l'appartenance au deck
--    - Renvoie les cartes modifiées/ajoutées (avec global_difficulty à jour)
--      et les états FSRS de l'utilisateur
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.sync_pull_delta(
  p_deck_id UUID,
  p_since TIMESTAMPTZ DEFAULT NULL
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

  SELECT COALESCE(jsonb_agg(row_to_json(c)), '[]'::JSONB)
  INTO v_updated_cards
  FROM (
    SELECT
      id, deck_id, author_id, anki_note_guid, card_type,
      front_json, back_json, tags, global_difficulty,
      total_reviews, difficulty_sum, status, flag_count, version, created_at, updated_at
    FROM public.cards
    WHERE deck_id = p_deck_id
      AND (p_since IS NULL OR updated_at > p_since)
    ORDER BY updated_at ASC, id ASC
  ) c;

  SELECT COALESCE(jsonb_agg(row_to_json(u)), '[]'::JSONB)
  INTO v_updated_states
  FROM (
    SELECT
      user_id, card_id, deck_id, state, stability, difficulty,
      reps, lapses, interval_days, due_at, last_reviewed_at, updated_at
    FROM public.user_card_states
    WHERE deck_id = p_deck_id
      AND user_id = v_user_id
      AND (p_since IS NULL OR updated_at > p_since)
    ORDER BY updated_at ASC, card_id ASC
  ) u;

  RETURN jsonb_build_object(
    'server_time', v_server_time,
    'cards', v_updated_cards,
    'user_card_states', v_updated_states
  );
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

-- ----------------------------------------------------------------------------
-- 3. sync_delta(p_deck_id, p_since, p_reviews, p_states)
--    - Façade unifiée définie dans docs/API_CONTRACT.md et docs/SCHEMA.sql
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
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.deck_members WHERE deck_id = p_deck_id AND user_id = v_user_id
  ) THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', p_deck_id;
  END IF;

  IF p_reviews IS NOT NULL AND jsonb_array_length(p_reviews) > 0 THEN
    PERFORM public.sync_push_reviews(p_reviews);
  END IF;

  IF p_states IS NOT NULL AND jsonb_array_length(p_states) > 0 THEN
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
    WHERE EXCLUDED.updated_at >= public.user_card_states.updated_at;
  END IF;

  RETURN public.sync_pull_delta(p_deck_id, p_since);
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

-- ----------------------------------------------------------------------------
-- 4. get_deck_leaderboard(p_deck_id UUID)
--    - Vérifie auth.uid() et l'appartenance au deck
--    - Calcule toutes les statistiques définies dans docs/SCHEMA.sql
-- ----------------------------------------------------------------------------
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
DECLARE
  v_user_id UUID := auth.uid();
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = p_deck_id AND dm.user_id = v_user_id
  ) THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', p_deck_id;
  END IF;

  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.deck_id = p_deck_id AND c.status = 'active'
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
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

-- Permissions d'exécution explicites
REVOKE ALL ON FUNCTION public.sync_push_reviews(JSONB) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.sync_push_reviews(JSONB) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.sync_pull_delta(UUID, TIMESTAMPTZ) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.sync_pull_delta(UUID, TIMESTAMPTZ) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.sync_delta(UUID, TIMESTAMPTZ, JSONB, JSONB) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.sync_delta(UUID, TIMESTAMPTZ, JSONB, JSONB) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.get_deck_leaderboard(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_deck_leaderboard(UUID) TO authenticated, service_role;


-- Source: backend/supabase/migrations/20261201000003_internal_rpc_permissions.sql
-- Helpers used by sync_delta are implementation details, not public PostgREST RPCs.
REVOKE ALL ON FUNCTION public.sync_push_reviews(JSONB) FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON FUNCTION public.sync_pull_delta(UUID, TIMESTAMPTZ) FROM PUBLIC, anon, authenticated, service_role;


-- Source: backend/supabase/migrations/20261201000004_global_leaderboard_and_decks_catalog.sql
-- Global leaderboard, public deck catalog, and one-click catalog membership.

CREATE OR REPLACE FUNCTION public.get_global_leaderboard()
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  total_xp BIGINT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  decks_count BIGINT
) AS $$
BEGIN
  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.deck_id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.status = 'active'
  ),
  mastery AS (
    SELECT
      ucs.user_id,
      (COUNT(*) FILTER (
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
      ))::BIGINT AS mastered_count,
      (COUNT(*) FILTER (WHERE ucs.reps > 0))::BIGINT AS reviewed_count,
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
      ), 0.0)::DOUBLE PRECISION AS weighted_score
    FROM public.user_card_states ucs
    JOIN active_cards ac ON ac.id = ucs.card_id AND ac.deck_id = ucs.deck_id
    GROUP BY ucs.user_id
  ),
  review_stats AS (
    SELECT
      rl.user_id,
      PERCENTILE_CONT(0.5) WITHIN GROUP (
        ORDER BY LEAST(rl.response_time_ms, 20000)
      )::DOUBLE PRECISION AS median_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (COUNT(*) FILTER (
          WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2
        ))::DOUBLE PRECISION / (COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0))::DOUBLE PRECISION
      END AS retention
    FROM public.review_logs rl
    GROUP BY rl.user_id
  ),
  streaks AS (
    SELECT
      dm.user_id,
      MAX(dm.current_streak)::INT AS current_streak,
      MAX(dm.longest_streak)::INT AS longest_streak,
      COUNT(*)::BIGINT AS decks_count
    FROM public.deck_members dm
    GROUP BY dm.user_id
  ),
  contributions AS (
    SELECT
      ac.author_id AS user_id,
      COUNT(DISTINCT ac.id)::BIGINT AS contribution_score
    FROM active_cards ac
    JOIN public.review_logs rl ON rl.card_id = ac.id AND rl.user_id <> ac.author_id
    WHERE ac.author_id IS NOT NULL
    GROUP BY ac.author_id
  )
  SELECT
    p.id AS user_id,
    p.username,
    p.avatar_url,
    p.total_xp,
    COALESCE(m.weighted_score, 0.0)::DOUBLE PRECISION AS weighted_mastery_score,
    COALESCE(m.mastered_count, 0)::BIGINT AS mastered_cards_count,
    COALESCE(m.reviewed_count, 0)::BIGINT AS total_cards_reviewed,
    rs.retention AS mature_retention_rate,
    COALESCE(rs.median_ms, 0.0)::DOUBLE PRECISION AS median_response_ms,
    COALESCE(s.current_streak, 0)::INT AS current_streak,
    COALESCE(s.longest_streak, 0)::INT AS longest_streak,
    COALESCE(c.contribution_score, 0)::BIGINT AS contribution_score,
    COALESCE(s.decks_count, 0)::BIGINT AS decks_count
  FROM public.profiles p
  LEFT JOIN mastery m ON m.user_id = p.id
  LEFT JOIN review_stats rs ON rs.user_id = p.id
  LEFT JOIN streaks s ON s.user_id = p.id
  LEFT JOIN contributions c ON c.user_id = p.id
  ORDER BY p.total_xp DESC, COALESCE(m.weighted_score, 0.0) DESC;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

CREATE OR REPLACE FUNCTION public.get_decks_catalog(p_search TEXT DEFAULT NULL)
RETURNS TABLE (
  id UUID,
  title TEXT,
  description TEXT,
  owner_id UUID,
  owner_username TEXT,
  member_count BIGINT,
  card_count BIGINT,
  is_member BOOLEAN,
  created_at TIMESTAMPTZ,
  updated_at TIMESTAMPTZ
) AS $$
DECLARE
  v_user_id UUID := auth.uid();
BEGIN
  RETURN QUERY
  SELECT
    d.id,
    d.title,
    d.description,
    d.owner_id,
    p.username AS owner_username,
    (SELECT COUNT(*) FROM public.deck_members dm WHERE dm.deck_id = d.id)::BIGINT AS member_count,
    (SELECT COUNT(*) FROM public.cards c WHERE c.deck_id = d.id AND c.status = 'active')::BIGINT AS card_count,
    EXISTS (
      SELECT 1 FROM public.deck_members dm
      WHERE dm.deck_id = d.id AND dm.user_id = v_user_id
    ) AS is_member,
    d.created_at,
    d.updated_at
  FROM public.decks d
  JOIN public.profiles p ON p.id = d.owner_id
  WHERE NULLIF(BTRIM(p_search), '') IS NULL
     OR d.title ILIKE '%' || BTRIM(p_search) || '%'
  ORDER BY
    (SELECT COUNT(*) FROM public.deck_members dm WHERE dm.deck_id = d.id) DESC,
    (SELECT COUNT(*) FROM public.cards c WHERE c.deck_id = d.id AND c.status = 'active') DESC,
    d.created_at DESC;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

CREATE OR REPLACE FUNCTION public.join_deck_from_catalog(p_deck_id UUID)
RETURNS BOOLEAN AS $$
DECLARE
  v_user_id UUID := auth.uid();
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (SELECT 1 FROM public.decks d WHERE d.id = p_deck_id) THEN
    RAISE EXCEPTION 'Deck not found';
  END IF;

  INSERT INTO public.deck_members (deck_id, user_id, role)
  VALUES (p_deck_id, v_user_id, 'member')
  ON CONFLICT (deck_id, user_id) DO NOTHING;

  RETURN TRUE;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_global_leaderboard() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_global_leaderboard() TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.get_decks_catalog(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_decks_catalog(TEXT) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.join_deck_from_catalog(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.join_deck_from_catalog(UUID) TO authenticated, service_role;

-- Source: backend/supabase/migrations/20261206000000_structured_card_types.sql
-- Extend supported card templates without changing stored content envelopes.
ALTER TABLE public.cards DROP CONSTRAINT IF EXISTS cards_card_type_check;
ALTER TABLE public.cards
  ADD CONSTRAINT cards_card_type_check
  CHECK (card_type IN ('basic', 'cloze', 'multiple', 'audio', 'drawing'));


-- Source: backend/supabase/migrations/20261228000000_allow_members_write_cards.sql
-- Allow all deck members (including role = 'member') to collaboratively add and edit cards.
DROP POLICY IF EXISTS "Ajout collaboratif de cartes par éditeurs/owners" ON public.cards;
DROP POLICY IF EXISTS "Ajout collaboratif de cartes par membres" ON public.cards;
CREATE POLICY "Ajout collaboratif de cartes par membres"
  ON public.cards FOR INSERT TO authenticated
  WITH CHECK (public.is_deck_member(deck_id, auth.uid()));

DROP POLICY IF EXISTS "Modification de carte par auteur ou owner" ON public.cards;
DROP POLICY IF EXISTS "Modification de carte par membres" ON public.cards;
CREATE POLICY "Modification de carte par membres"
  ON public.cards FOR UPDATE TO authenticated
  USING (public.is_deck_member(deck_id, auth.uid()))
  WITH CHECK (public.is_deck_member(deck_id, auth.uid()));

-- Source: backend/supabase/migrations/20261229000000_overall_retention_rate.sql
-- Add overall_retention_rate (rating >= 2 across all review_logs) alongside mature_retention_rate.

DROP FUNCTION IF EXISTS public.get_deck_leaderboard(UUID);
CREATE OR REPLACE FUNCTION public.get_deck_leaderboard(p_deck_id UUID)
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  overall_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  total_deck_xp BIGINT
) AS $$
DECLARE
  v_user_id UUID := auth.uid();
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = p_deck_id AND dm.user_id = v_user_id
  ) THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', p_deck_id;
  END IF;

  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.deck_id = p_deck_id AND c.status = 'active'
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
      END AS retention,
      CASE
        WHEN COUNT(*) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*)::DOUBLE PRECISION
        )
      END AS overall_retention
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
    rs.overall_retention AS overall_retention_rate,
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
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_deck_leaderboard(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_deck_leaderboard(UUID) TO authenticated, service_role;

DROP FUNCTION IF EXISTS public.get_global_leaderboard();
CREATE OR REPLACE FUNCTION public.get_global_leaderboard()
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  total_xp BIGINT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  overall_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  decks_count BIGINT
) AS $$
BEGIN
  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.deck_id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.status = 'active'
  ),
  mastery AS (
    SELECT
      ucs.user_id,
      (COUNT(*) FILTER (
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
      ))::BIGINT AS mastered_count,
      (COUNT(*) FILTER (WHERE ucs.reps > 0))::BIGINT AS reviewed_count,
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
      ), 0.0)::DOUBLE PRECISION AS weighted_score
    FROM public.user_card_states ucs
    JOIN active_cards ac ON ac.id = ucs.card_id AND ac.deck_id = ucs.deck_id
    GROUP BY ucs.user_id
  ),
  review_stats AS (
    SELECT
      rl.user_id,
      PERCENTILE_CONT(0.5) WITHIN GROUP (
        ORDER BY LEAST(rl.response_time_ms, 20000)
      )::DOUBLE PRECISION AS median_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (COUNT(*) FILTER (
          WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2
        ))::DOUBLE PRECISION / (COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0))::DOUBLE PRECISION
      END AS retention,
      CASE
        WHEN COUNT(*) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*)::DOUBLE PRECISION
        )
      END AS overall_retention
    FROM public.review_logs rl
    GROUP BY rl.user_id
  ),
  streaks AS (
    SELECT
      dm.user_id,
      MAX(dm.current_streak)::INT AS current_streak,
      MAX(dm.longest_streak)::INT AS longest_streak,
      COUNT(*)::BIGINT AS decks_count
    FROM public.deck_members dm
    GROUP BY dm.user_id
  ),
  contributions AS (
    SELECT
      ac.author_id AS user_id,
      COUNT(DISTINCT ac.id)::BIGINT AS contribution_score
    FROM active_cards ac
    JOIN public.review_logs rl ON rl.card_id = ac.id AND rl.user_id <> ac.author_id
    WHERE ac.author_id IS NOT NULL
    GROUP BY ac.author_id
  )
  SELECT
    p.id AS user_id,
    p.username,
    p.avatar_url,
    p.total_xp,
    COALESCE(m.weighted_score, 0.0)::DOUBLE PRECISION AS weighted_mastery_score,
    COALESCE(m.mastered_count, 0)::BIGINT AS mastered_cards_count,
    COALESCE(m.reviewed_count, 0)::BIGINT AS total_cards_reviewed,
    rs.retention AS mature_retention_rate,
    rs.overall_retention AS overall_retention_rate,
    COALESCE(rs.median_ms, 0.0)::DOUBLE PRECISION AS median_response_ms,
    COALESCE(s.current_streak, 0)::INT AS current_streak,
    COALESCE(s.longest_streak, 0)::INT AS longest_streak,
    COALESCE(c.contribution_score, 0)::BIGINT AS contribution_score,
    COALESCE(s.decks_count, 0)::BIGINT AS decks_count
  FROM public.profiles p
  LEFT JOIN mastery m ON m.user_id = p.id
  LEFT JOIN review_stats rs ON rs.user_id = p.id
  LEFT JOIN streaks s ON s.user_id = p.id
  LEFT JOIN contributions c ON c.user_id = p.id
  ORDER BY p.total_xp DESC, COALESCE(m.weighted_score, 0.0) DESC;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_global_leaderboard() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_global_leaderboard() TO authenticated, service_role;

-- Source: backend/supabase/migrations/20261229000001_velocity_cap_5min.sql
-- Raise leaderboard response time cap from 20s (20000 ms) to 5 min (300000 ms).
-- The Bayesian global_difficulty trigger keeps its 20s cap intentionally.

DROP FUNCTION IF EXISTS public.get_deck_leaderboard(UUID);
CREATE OR REPLACE FUNCTION public.get_deck_leaderboard(p_deck_id UUID)
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  overall_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  total_deck_xp BIGINT
) AS $$
DECLARE
  v_user_id UUID := auth.uid();
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = p_deck_id AND dm.user_id = v_user_id
  ) THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', p_deck_id;
  END IF;

  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.deck_id = p_deck_id AND c.status = 'active'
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
        ORDER BY LEAST(rl.response_time_ms, 300000)
      ) AS med_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0)::DOUBLE PRECISION
        )
      END AS retention,
      CASE
        WHEN COUNT(*) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*)::DOUBLE PRECISION
        )
      END AS overall_retention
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
    rs.overall_retention AS overall_retention_rate,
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
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_deck_leaderboard(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_deck_leaderboard(UUID) TO authenticated, service_role;

DROP FUNCTION IF EXISTS public.get_global_leaderboard();
CREATE OR REPLACE FUNCTION public.get_global_leaderboard()
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  total_xp BIGINT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  overall_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  decks_count BIGINT
) AS $$
BEGIN
  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.deck_id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.status = 'active'
  ),
  mastery AS (
    SELECT
      ucs.user_id,
      (COUNT(*) FILTER (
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
      ))::BIGINT AS mastered_count,
      (COUNT(*) FILTER (WHERE ucs.reps > 0))::BIGINT AS reviewed_count,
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
      ), 0.0)::DOUBLE PRECISION AS weighted_score
    FROM public.user_card_states ucs
    JOIN active_cards ac ON ac.id = ucs.card_id AND ac.deck_id = ucs.deck_id
    GROUP BY ucs.user_id
  ),
  review_stats AS (
    SELECT
      rl.user_id,
      PERCENTILE_CONT(0.5) WITHIN GROUP (
        ORDER BY LEAST(rl.response_time_ms, 300000)
      )::DOUBLE PRECISION AS median_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (COUNT(*) FILTER (
          WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2
        ))::DOUBLE PRECISION / (COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0))::DOUBLE PRECISION
      END AS retention,
      CASE
        WHEN COUNT(*) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*)::DOUBLE PRECISION
        )
      END AS overall_retention
    FROM public.review_logs rl
    GROUP BY rl.user_id
  ),
  streaks AS (
    SELECT
      dm.user_id,
      MAX(dm.current_streak)::INT AS current_streak,
      MAX(dm.longest_streak)::INT AS longest_streak,
      COUNT(*)::BIGINT AS decks_count
    FROM public.deck_members dm
    GROUP BY dm.user_id
  ),
  contributions AS (
    SELECT
      ac.author_id AS user_id,
      COUNT(DISTINCT ac.id)::BIGINT AS contribution_score
    FROM active_cards ac
    JOIN public.review_logs rl ON rl.card_id = ac.id AND rl.user_id <> ac.author_id
    WHERE ac.author_id IS NOT NULL
    GROUP BY ac.author_id
  )
  SELECT
    p.id AS user_id,
    p.username,
    p.avatar_url,
    p.total_xp,
    COALESCE(m.weighted_score, 0.0)::DOUBLE PRECISION AS weighted_mastery_score,
    COALESCE(m.mastered_count, 0)::BIGINT AS mastered_cards_count,
    COALESCE(m.reviewed_count, 0)::BIGINT AS total_cards_reviewed,
    rs.retention AS mature_retention_rate,
    rs.overall_retention AS overall_retention_rate,
    COALESCE(rs.median_ms, 0.0)::DOUBLE PRECISION AS median_response_ms,
    COALESCE(s.current_streak, 0)::INT AS current_streak,
    COALESCE(s.longest_streak, 0)::INT AS longest_streak,
    COALESCE(c.contribution_score, 0)::BIGINT AS contribution_score,
    COALESCE(s.decks_count, 0)::BIGINT AS decks_count
  FROM public.profiles p
  LEFT JOIN mastery m ON m.user_id = p.id
  LEFT JOIN review_stats rs ON rs.user_id = p.id
  LEFT JOIN streaks s ON s.user_id = p.id
  LEFT JOIN contributions c ON c.user_id = p.id
  ORDER BY p.total_xp DESC, COALESCE(m.weighted_score, 0.0) DESC;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_global_leaderboard() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_global_leaderboard() TO authenticated, service_role;


-- Source: backend/supabase/migrations/20261229000002_reset_velocity_to_flip_time.sql
-- Reset velocity measurements after fixing response_time_ms to measure recto -> Flip only.
-- Existing XP, streaks, retention, review counts, and FSRS states are preserved.

UPDATE public.review_logs
SET response_time_ms = 0
WHERE response_time_ms <> 0;

DROP FUNCTION IF EXISTS public.get_deck_leaderboard(UUID);
CREATE OR REPLACE FUNCTION public.get_deck_leaderboard(p_deck_id UUID)
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  overall_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  total_deck_xp BIGINT
) AS $$
DECLARE
  v_user_id UUID := auth.uid();
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Unauthorized';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM public.deck_members dm WHERE dm.deck_id = p_deck_id AND dm.user_id = v_user_id
  ) THEN
    RAISE EXCEPTION 'Forbidden: user is not a member of deck %', p_deck_id;
  END IF;

  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.deck_id = p_deck_id AND c.status = 'active'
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
        ORDER BY LEAST(rl.response_time_ms, 300000)
      ) FILTER (WHERE rl.response_time_ms > 0) AS med_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0)::DOUBLE PRECISION
        )
      END AS retention,
      CASE
        WHEN COUNT(*) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*)::DOUBLE PRECISION
        )
      END AS overall_retention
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
    rs.overall_retention AS overall_retention_rate,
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
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_deck_leaderboard(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_deck_leaderboard(UUID) TO authenticated, service_role;

DROP FUNCTION IF EXISTS public.get_global_leaderboard();
CREATE OR REPLACE FUNCTION public.get_global_leaderboard()
RETURNS TABLE (
  user_id UUID,
  username TEXT,
  avatar_url TEXT,
  total_xp BIGINT,
  weighted_mastery_score DOUBLE PRECISION,
  mastered_cards_count BIGINT,
  total_cards_reviewed BIGINT,
  mature_retention_rate DOUBLE PRECISION,
  overall_retention_rate DOUBLE PRECISION,
  median_response_ms DOUBLE PRECISION,
  current_streak INT,
  longest_streak INT,
  contribution_score BIGINT,
  decks_count BIGINT
) AS $$
BEGIN
  RETURN QUERY
  WITH active_cards AS (
    SELECT c.id, c.deck_id, c.author_id, c.global_difficulty
    FROM public.cards c
    WHERE c.status = 'active'
  ),
  mastery AS (
    SELECT
      ucs.user_id,
      (COUNT(*) FILTER (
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
      ))::BIGINT AS mastered_count,
      (COUNT(*) FILTER (WHERE ucs.reps > 0))::BIGINT AS reviewed_count,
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
      ), 0.0)::DOUBLE PRECISION AS weighted_score
    FROM public.user_card_states ucs
    JOIN active_cards ac ON ac.id = ucs.card_id AND ac.deck_id = ucs.deck_id
    GROUP BY ucs.user_id
  ),
  review_stats AS (
    SELECT
      rl.user_id,
      PERCENTILE_CONT(0.5) WITHIN GROUP (
        ORDER BY LEAST(rl.response_time_ms, 300000)
      ) FILTER (WHERE rl.response_time_ms > 0)::DOUBLE PRECISION AS median_ms,
      CASE
        WHEN COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0) = 0 THEN NULL
        ELSE (COUNT(*) FILTER (
          WHERE rl.elapsed_days >= 21.0 AND rl.rating >= 2
        ))::DOUBLE PRECISION / (COUNT(*) FILTER (WHERE rl.elapsed_days >= 21.0))::DOUBLE PRECISION
      END AS retention,
      CASE
        WHEN COUNT(*) = 0 THEN NULL
        ELSE (
          COUNT(*) FILTER (WHERE rl.rating >= 2)::DOUBLE PRECISION
          / COUNT(*)::DOUBLE PRECISION
        )
      END AS overall_retention
    FROM public.review_logs rl
    GROUP BY rl.user_id
  ),
  streaks AS (
    SELECT
      dm.user_id,
      MAX(dm.current_streak)::INT AS current_streak,
      MAX(dm.longest_streak)::INT AS longest_streak,
      COUNT(*)::BIGINT AS decks_count
    FROM public.deck_members dm
    GROUP BY dm.user_id
  ),
  contributions AS (
    SELECT
      ac.author_id AS user_id,
      COUNT(DISTINCT ac.id)::BIGINT AS contribution_score
    FROM active_cards ac
    JOIN public.review_logs rl ON rl.card_id = ac.id AND rl.user_id <> ac.author_id
    WHERE ac.author_id IS NOT NULL
    GROUP BY ac.author_id
  )
  SELECT
    p.id AS user_id,
    p.username,
    p.avatar_url,
    p.total_xp,
    COALESCE(m.weighted_score, 0.0)::DOUBLE PRECISION AS weighted_mastery_score,
    COALESCE(m.mastered_count, 0)::BIGINT AS mastered_cards_count,
    COALESCE(m.reviewed_count, 0)::BIGINT AS total_cards_reviewed,
    rs.retention AS mature_retention_rate,
    rs.overall_retention AS overall_retention_rate,
    COALESCE(rs.median_ms, 0.0)::DOUBLE PRECISION AS median_response_ms,
    COALESCE(s.current_streak, 0)::INT AS current_streak,
    COALESCE(s.longest_streak, 0)::INT AS longest_streak,
    COALESCE(c.contribution_score, 0)::BIGINT AS contribution_score,
    COALESCE(s.decks_count, 0)::BIGINT AS decks_count
  FROM public.profiles p
  LEFT JOIN mastery m ON m.user_id = p.id
  LEFT JOIN review_stats rs ON rs.user_id = p.id
  LEFT JOIN streaks s ON s.user_id = p.id
  LEFT JOIN contributions c ON c.user_id = p.id
  ORDER BY p.total_xp DESC, COALESCE(m.weighted_score, 0.0) DESC;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp;

REVOKE ALL ON FUNCTION public.get_global_leaderboard() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_global_leaderboard() TO authenticated, service_role;
