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
