-- Extend supported card templates without changing stored content envelopes.
ALTER TABLE public.cards DROP CONSTRAINT IF EXISTS cards_card_type_check;
ALTER TABLE public.cards
  ADD CONSTRAINT cards_card_type_check
  CHECK (card_type IN ('basic', 'cloze', 'multiple', 'audio', 'drawing'));
