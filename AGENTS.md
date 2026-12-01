# AGENTS.md — Règles d'exécution pour l'agent IA autonome

## 1. Vue d'ensemble du projet
Application Android de répétition espacée collaborative et gamifiée (alternative moderne à AnkiDroid), fonctionnant en **offline-first** avec synchronisation delta vers **Supabase (PostgreSQL + Auth + Storage)**.
- **Instance Supabase :** `https://qgsrqhjqfwhjswfqbmgf.supabase.co`
- **Variables d'environnement :** Chargées exclusivement depuis `.env` à la racine (`SUPABASE_URL`, `SUPABASE_ANON_KEY`, `SUPABASE_SERVICE_ROLE_KEY`, `DATABASE_URL`). Ne jamais écrire de secrets en dur dans le code ou les fichiers suivis par Git.

## 2. Architecture & Stack technique (strictes)
- **Monorepo :**
  - `/android` : Kotlin, Jetpack Compose (Material 3), Room (SQLite local), Ktor Client, Kotlinx Serialization, Coroutines/Flow, Robolectric + JUnit4.
  - `/backend` : Python 3.11+, FastAPI, `psycopg[binary]`, `supabase`, `zstandard`, `beautifulsoup4`, `pytest`.
  - `/docs` : `SCHEMA.sql`, `API_CONTRACT.md`, `TASKS.md`.
  - `/tests/fixtures` : `sample_deck.apkg` (jeu de test réel Anki).
- **Algorithme de répétition espacée :** Implémenter **uniquement FSRS-4.5/5** (`Difficulty D ∈ [1.0, 10.0]`, `Stability S > 0`, `Retrievability R(t, S) = (1 + (19/81) * (t / S))^(-0.5)`). **Interdiction stricte** d'utiliser SM-2.
- **Difficulté unifiée :** Lorsqu'un utilisateur découvre une carte pour la première fois (`reps == 0`), sa difficulté initiale `D` doit être initialisée à `card.global_difficulty` (et non à une constante fixe).
- **Médias :** Tous les fichiers audio/images extraits d'un `.apkg` ou créés in-app sont renommés par leur hash **SHA-256** (`<sha256>.<ext>`) et stockés dans le bucket Supabase Storage `card-media`.

## 3. Commandes de validation obligatoires
Avant de marquer une tâche comme terminée ou de faire un commit, exécuter les vérifications correspondantes et exiger un code de sortie `0` :
- **Tests Backend & Parseur `.apkg` :**
  ```bash
  pytest -v

```

* **Tests Unitaires Android (sans émulateur, via Robolectric) :**
```bash
cd android && ./gradlew testDebugUnitTest

```


* **Compilation APK Debug :**
```bash
cd android && ./gradlew assembleDebug

```



## 4. Règles de travail & Garde-fous

1. **Une tâche à la fois :** Lire `docs/TASKS.md`, sélectionner uniquement la première tâche non cochée `[ ]`, annoncer les fichiers à créer/modifier, implémenter, exécuter les tests, cocher `[x]` dans `docs/TASKS.md`, puis commiter.
2. **Intégrité des tests :** Ne jamais modifier, affaiblir ou supprimer une assertion de test pour faire passer une suite en échec. Corriger le code applicatif.
3. **Contrat de données unique :** Les noms de champs JSON entre `/backend`, `docs/API_CONTRACT.md` et les `@SerialName` Kotlin dans `/android` doivent correspondre exactement (format `snake_case`).
4. **Offline-First :** L'application Android ne doit jamais bloquer l'interface sur un appel réseau pendant une session de révision. Toute révision est écrite immédiatement dans Room (`review_logs` + `user_card_states`) avec `synced = false`, puis poussée via `sync_delta`.
5. **Commandes interdites :** Ne jamais exécuter `git push --force`, `rm -rf` hors dossiers de build, ni supprimer des données en production sans validation explicite.


