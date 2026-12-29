# TASKS.md — Feuille de route atomique pour l'agent IA

> **Consigne :** Traiter une seule tâche non cochée par session. Valider tous les tests en CLI avant de cocher `[x]` et de commiter.

## Phase 1 — Base de données Supabase & Parseur `.apkg` (Backend Python)
- [x] **T1.1 — Déploiement du schéma SQL :** Appliquer `docs/SCHEMA.sql` sur l'instance Supabase via `DATABASE_URL` (depuis `.env`), créer le bucket Storage public `card-media` s'il n'existe pas, et écrire un test d'intégration `backend/tests/test_schema.py` vérifiant l'insertion d'un `review_log` et le recalcul automatique de `global_difficulty` via trigger.
- [x] **T1.2-K — Module Kotlin pur `:core:anki-parser` :** Ajouter un parseur JVM/Android des archives `.apkg` avec SQLite et Zstandard, extraction des cartes basiques et cloze, résolution des médias par SHA-256 et tests JUnit sur la fixture réelle.
- [x] **T1.2 — Parseur `.apkg` pur (extraction & normalisation) :** Créer `backend/app/apkg_parser.py` capable de lire une archive `.apkg` (ZIP + décompression Zstd si `collection.anki21b`), extraire les `notes` (séparateur `0x1f`), détecter `basic` vs `cloze` (`{{c1::...}}`), nettoyer le HTML, résoudre le fichier `media` et calculer le hash SHA-256 de chaque fichier média. Valider avec `pytest` sur `tests/fixtures/sample_deck.apkg`.
- [x] **T1.3 — Pipeline d'import Supabase & API FastAPI :** Créer `backend/app/importer.py` et `backend/app/main.py` (`POST /api/v1/decks/{deck_id}/import-apkg`) pour uploader les médias dédupliqués par SHA-256 vers `card-media` et faire un upsert idempotent des cartes (`ON CONFLICT (deck_id, anki_note_guid)`). Tester avec `pytest` sur `tests/fixtures/sample_deck.apkg`.

## Phase 2 — Noyau FSRS & Gamification (Module pur Kotlin)
- [x] **T2.1 — Moteur FSRS-4.5/5 en Kotlin :** Implémenter `FsrsScheduler.kt` dans `/android` (calcul de retrievability `R`, mise à jour de `Difficulty D` et `Stability S` pour les notes `1=Again, 2=Hard, 3=Good, 4=Easy`, calcul des prochains intervalles). Initialiser `D` avec `card.globalDifficulty` lors de la première révision. Couvrir tous les cas limites via tests unitaires JUnit4 (`FsrsSchedulerTest.kt`).
- [x] **T2.2 — Moteur de Combo & XP :** Implémenter `GamificationEngine.kt` (multiplicateur de combo sur série sans `Again`, bonus de rapidité sous 5 secondes, malus/reset propre sur échec) et ses tests unitaires (`GamificationEngineTest.kt`).

## Phase 3 — Couche Data Offline-First & Delta Sync (Android Room + Ktor)
- [x] **T3.1 — Base locale Room & DAOs :** Créer les entités Room (`DeckEntity`, `CardEntity`, `UserCardStateEntity`, `ReviewLogEntity` avec flag `isSynced`) et leurs DAOs (requête des cartes dues, file d'attente des logs non synchronisés). Tester avec Robolectric (`LocalDatabaseTest.kt`).
- [x] **T3.2 — Client Supabase & Delta Sync :** Implémenter les DTO `@Serializable` alignés sur `docs/API_CONTRACT.md`, le client Ktor (`SupabaseApiClient.kt`) et le `SyncRepository.kt` (push `review_logs` + `user_card_states`, pull `cards` + `global_difficulty` via `sync_delta`, mise en cache locale des médias audio/image). Tester avec un client Ktor mocké (`SyncRepositoryTest.kt`).

## Phase 4 — Interface Jetpack Compose & Gamification (Android UI)
- [x] **T4.1 — Écran d'authentification & Liste des paquets :** Implémenter la connexion Supabase Auth, la création de paquet, la jointure via `invite_code`, et l'écran d'accueil affichant le nombre de cartes dues et le streak par paquet.
- [x] **T4.2 — Écran de révision gamifié :** Implémenter l'affichage des cartes (`basic` et rendu interactif des `cloze`), lecture audio des médias, jauge de combo animée, gain d'XP en direct, affichage de la difficulté communautaire (`D_global`) et boutons `Again / Hard / Good / Easy` affichant le prochain intervalle FSRS.
- [x] **T4.3 — Ajout collaboratif & Signalement in-app :** Ajouter l'écran de création/édition de carte dans un paquet partagé (avec upload d'image/audio vers `card-media`) et le bouton de signalement (`card_flags`).
- [x] **T4.4 — Écran Leaderboard & Statistiques détaillées :** Implémenter l'écran Leaderboard d'un paquet consommant `get_deck_leaderboard`, avec podium, tri par **Maîtrise Pondérée**, **Rétention Mature**, **Vélocité**, **Régularité** et **Contributions**, graphique comparatif de rétention et Top 5 des cartes difficiles.
- [x] **T4.5 — Import mobile Anki `.apkg` :** Ajouter le sélecteur de fichier, la progression d'extraction/déduplication SHA-256, l'insertion Room idempotente et la synchronisation delta dans un paquet existant ou partagé.

## Phase 5 — Refonte Duolingo & découverte sociale
- [x] **T5.1 — RPC classement global et catalogue :** Ajouter `get_global_leaderboard`, `get_decks_catalog` et `join_deck_from_catalog` dans une migration, synchroniser le schéma et le contrat API, et couvrir permissions, métriques, recherche, tri et jointure idempotente avec pytest.
- [x] **T5.2 — Data Android pour catalogue et classement global :** Ajouter les DTO snake_case, RPC distantes et fonctions Repository offline-first pour lire le classement/catalogue et rejoindre un paquet en le mettant en cache localement.
- [x] **T5.3 — Design system Duolingo :** Définir les palettes clair/sombre et la typographie, puis créer DuoButton, DuoCard, DuoProgressBar et DuoStatPill.
- [x] **T5.4 — Navigation principale à trois onglets :** Séparer Mes paquets, Classements et Explorer des écrans immersifs, ajouter la barre inférieure emoji et gérer le retour Android.
- [x] **T5.5 — Écrans Mes paquets, détail et Explorer :** Refaire DecksScreen/DeckDetail, implémenter la recherche et la jointure catalogue, et ajouter les tests Explorer/navigation.
- [x] **T5.6 — Classements globaux et par paquet :** Ajouter sélection globale/par paquet, métriques triables et podium, avec ViewModel et tests adaptés.
- [x] **T5.7 — Harmonisation Auth, révision, édition et import :** Appliquer les composants Duolingo aux écrans restants et compléter les tests UI Robolectric sans modifier FSRS ni CardWebView.

## Phase 6 — Nouveaux modèles de cartes
- [x] **T6.1 — Modèles multiple, audio et dessin :** Ajouter la sérialisation versionnée, la création, l'aperçu et les contrôles de révision offline-first, étendre le contrat SQL/API et couvrir les parcours avec des tests ciblés.
- [x] **T6.2 — Quota de nouvelles cartes et révisions anticipées :** Limiter le quota journalier aux seules nouvelles cartes, permettre de poursuivre avec les cartes déjà vues et proposer la révision anticipée après épuisement des nouvelles cartes autorisées.
- [x] **T6.3 — Compteur et progression du paquet :** Afficher dans le bouton le nombre exact de cartes dues et de nouvelles cartes autorisées aujourd'hui, et segmenter la progression selon les quatre états FSRS.
- [x] **T6.4 — Conserver la longueur de progression du deck :** Limiter les segments colorés de la barre aux proportions de progression déjà affichées avant le découpage par état.
- [x] **T6.5 — Aligner le segment rouge sur les cartes à réapprendre :** Associer le rouge à l'état FSRS `relearning` produit par une réponse « À revoir », et vérifier les couleurs des compteurs d'états.
