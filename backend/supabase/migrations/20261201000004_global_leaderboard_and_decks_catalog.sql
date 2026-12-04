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
