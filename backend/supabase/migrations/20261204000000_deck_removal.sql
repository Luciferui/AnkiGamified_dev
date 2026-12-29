-- Allow a deck owner to remove their deck from the app.
DROP POLICY IF EXISTS "Suppression de deck par owner" ON public.decks;
CREATE POLICY "Suppression de deck par owner"
  ON public.decks FOR DELETE TO authenticated
  USING (auth.uid() = owner_id);
