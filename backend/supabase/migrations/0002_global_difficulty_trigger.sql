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
