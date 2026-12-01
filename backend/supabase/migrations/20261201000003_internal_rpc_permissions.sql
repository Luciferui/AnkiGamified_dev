-- Helpers used by sync_delta are implementation details, not public PostgREST RPCs.
REVOKE ALL ON FUNCTION public.sync_push_reviews(JSONB) FROM PUBLIC, anon, authenticated, service_role;
REVOKE ALL ON FUNCTION public.sync_pull_delta(UUID, TIMESTAMPTZ) FROM PUBLIC, anon, authenticated, service_role;
