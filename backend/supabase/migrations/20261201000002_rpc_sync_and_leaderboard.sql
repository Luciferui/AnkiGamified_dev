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
