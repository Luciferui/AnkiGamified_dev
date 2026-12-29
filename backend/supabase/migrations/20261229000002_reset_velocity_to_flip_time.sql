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
