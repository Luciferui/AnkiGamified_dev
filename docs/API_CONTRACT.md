# API_CONTRACT.md — Contrat d'interface Client Android <-> Serveur

Tous les échanges utilisent `Content-Type: application/json`, encodage UTF-8, dates au format ISO-8601 UTC (`2026-12-01T15:00:00Z`), et clés JSON en `snake_case`.

## 1. Authentification & En-têtes requis
- **App Android -> Supabase PostgREST / RPC :**
  - `apikey: <SUPABASE_ANON_KEY>`
  - `Authorization: Bearer <USER_JWT_ACCESS_TOKEN>`
- **Scripts d'import / Backend Admin :**
  - `apikey: <SUPABASE_SERVICE_ROLE_KEY>`
  - `Authorization: Bearer <SUPABASE_SERVICE_ROLE_KEY>`

---

## 2. Synchronisation Delta (Offline-First)

### `POST /rest/v1/rpc/sync_delta`
Envoie les révisions effectuées hors-ligne, met à jour les états FSRS et récupère les nouvelles cartes ainsi que les difficultés globales recalculées (`global_difficulty`) depuis `since`.

**Requête JSON :**
```json
{
  "p_deck_id": "550e8400-e29b-41d4-a716-446655440000",
  "p_since": "2026-12-01T10:00:00Z",
  "p_reviews": [
    {
      "id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
      "card_id": "123e4567-e89b-12d3-a456-426614174000",
      "rating": 3,
      "response_time_ms": 2450,
      "combo_count": 4,
      "xp_earned": 18,
      "scheduled_days": 3.2,
      "elapsed_days": 1.0,
      "reviewed_at": "2026-12-01T14:22:10Z"
    }
  ],
  "p_states": [
    {
      "card_id": "123e4567-e89b-12d3-a456-426614174000",
      "state": "review",
      "stability": 3.2,
      "difficulty": 5.4,
      "reps": 2,
      "lapses": 0,
      "interval_days": 3.2,
      "due_at": "2026-12-04T14:22:10Z",
      "last_reviewed_at": "2026-12-01T14:22:10Z",
      "updated_at": "2026-12-01T14:22:10Z"
    }
  ]
}

```

**Réponse `200 OK` :**

```json
{
  "server_time": "2026-12-01T14:25:00Z",
  "cards": [
    {
      "id": "123e4567-e89b-12d3-a456-426614174000",
      "deck_id": "550e8400-e29b-41d4-a716-446655440000",
      "author_id": "770e8400-e29b-41d4-a716-446655440111",
      "anki_note_guid": "abc123xyz",
      "card_type": "cloze",
      "front_json": {
        "text": "La capitale du Japon est {{c1::Tokyo}}.",
        "html": "La capitale du Japon est <b>{{c1::Tokyo}}</b>.",
        "media": ["e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855.mp3"],
        "css": ".card { font-family: arial; text-align: center; }",
        "type_answer": "Tokyo"
      },
      "back_json": {
        "text": "Tokyo (東京)",
        "html": "Tokyo (東京)",
        "media": []
      },
      "tags": ["geographie", "japon"],
      "global_difficulty": 4.92,
      "total_reviews": 12,
      "difficulty_sum": 43.7,
      "status": "active",
      "flag_count": 0,
      "version": 1,
      "created_at": "2026-11-30T09:00:00Z",
      "updated_at": "2026-12-01T14:25:00Z"
    }
  ],
  "user_card_states": []
}

```

**Codes d'erreur :**

* `401 Unauthorized` : JWT absent ou expiré.
* `400 / 403` (`Forbidden: user is not a member of deck`) : L'utilisateur n'appartient pas au paquet.

---

## 3. Leaderboard & Statistiques par Paquet

### `POST /rest/v1/rpc/get_global_leaderboard`

Retourne tous les profils, y compris ceux sans révision. Le classement par défaut trie par `total_xp DESC`, puis `weighted_mastery_score DESC`. La maîtrise pondérée additionne la difficulté globale des cartes actives dont la rétention FSRS calculée est au moins 0,90 ; `mastered_cards_count` et `total_cards_reviewed` comptent les cartes actives distinctes avec état utilisateur. La rétention mature utilise les journaux espacés d'au moins 21 jours (`rating >= 2` est une réussite) ; `overall_retention_rate` calcule ce même taux de réussite sur l'ensemble des révisions (`rating >= 2`), disponible dès le premier jour (`null` si aucune révision). La vélocité est la médiane des temps plafonnés à 300 000 ms (5 min), le streak est le maximum parmi les paquets et `decks_count` le nombre d'adhésions.

**Réponse `200 OK` :**

```json
[
  {
    "user_id": "770e8400-e29b-41d4-a716-446655440111",
    "username": "marcel",
    "avatar_url": null,
    "total_xp": 1540,
    "weighted_mastery_score": 142.65,
    "mastered_cards_count": 28,
    "total_cards_reviewed": 45,
    "mature_retention_rate": 0.92,
    "overall_retention_rate": 0.88,
    "median_response_ms": 1850.0,
    "current_streak": 7,
    "longest_streak": 14,
    "contribution_score": 12,
    "decks_count": 4
  }
]
```

### `POST /rest/v1/rpc/get_decks_catalog`

**Requête JSON :** `{"p_search": "physique"}` (ou `{"p_search": null}` pour le catalogue complet). La recherche non vide filtre `title ILIKE '%p_search%'`. Tous les paquets sont inclus, même si `is_public = false`. `member_count` inclut les propriétaires, `card_count` compte les cartes actives, et les résultats sont triés par `member_count DESC`, `card_count DESC`, puis `created_at DESC`.

**Réponse `200 OK` :**

```json
[
  {
    "id": "550e8400-e29b-41d4-a716-446655440000",
    "title": "Physique",
    "description": "Notions fondamentales",
    "owner_id": "770e8400-e29b-41d4-a716-446655440111",
    "owner_username": "marcel",
    "member_count": 12,
    "card_count": 80,
    "is_member": false,
    "created_at": "2026-11-30T09:00:00Z",
    "updated_at": "2026-12-01T14:25:00Z"
  }
]
```

### `POST /rest/v1/rpc/join_deck_from_catalog`

**Requête JSON :** `{"p_deck_id": "550e8400-e29b-41d4-a716-446655440000"}`. Ajoute l'utilisateur authentifié comme `member`, sans code d'invitation. L'opération est idempotente et retourne `true`.

Les trois RPC sont en `SECURITY DEFINER` et accordées à `authenticated` et `service_role`.

### `POST /rest/v1/rpc/get_deck_leaderboard`

**Requête JSON :**

```json
{
  "p_deck_id": "550e8400-e29b-41d4-a716-446655440000"
}

```

**Réponse `200 OK` :**

```json
[
  {
    "user_id": "770e8400-e29b-41d4-a716-446655440111",
    "username": "marcel",
    "avatar_url": null,
    "weighted_mastery_score": 142.65,
    "mastered_cards_count": 28,
    "total_cards_reviewed": 45,
    "mature_retention_rate": 0.92,
    "overall_retention_rate": 0.88,
    "median_response_ms": 1850.0,
    "current_streak": 7,
    "longest_streak": 14,
    "contribution_score": 12,
    "total_deck_xp": 1540
  }
]

```

---

## 4. Ajout Collaboratif & Signalement de Cartes

### `POST /rest/v1/cards` (Ajout d'une carte dans le paquet commun)

**En-tête additionnel :** `Prefer: return=representation`

**Requête JSON :**

```json
{
  "deck_id": "550e8400-e29b-41d4-a716-446655440000",
  "author_id": "770e8400-e29b-41d4-a716-446655440111",
  "card_type": "basic",
  "front_json": { "text": "Recto", "html": "Recto", "media": [] },
  "back_json": { "text": "Verso", "html": "Verso", "media": [] },
  "tags": ["vocabulaire"]
}

```

Les valeurs acceptées par `card_type` sont `basic`, `cloze`, `multiple`, `audio` et `drawing`. `front_json` et `back_json` restent des enveloppes JSONB. Les anciens contenus `basic`/`cloze` (notamment `text`, `html`, `media`, `css` et `type_answer`) restent valides sans migration des lignes existantes. Pour les nouveaux contenus structurés, `schema_version` vaut `1`.

**Réponses multiples — réponses attendues uniquement dans le verso :**

```json
{
  "card_type": "multiple",
  "front_json": {
    "schema_version": 1,
    "text": "Nommez les planètes telluriques.",
    "html": "Nommez les planètes telluriques.",
    "fields": [
      { "id": "f1", "label": "Planète 1" },
      { "id": "f2", "label": "Planète 2" }
    ],
    "media": []
  },
  "back_json": {
    "schema_version": 1,
    "text": "Planète 1: Mercure\nPlanète 2: Vénus",
    "html": "<b>Planète 1:</b> Mercure<br><b>Planète 2:</b> Vénus",
    "answers": [
      { "field_id": "f1", "answer": "Mercure" },
      { "field_id": "f2", "answer": "Vénus" }
    ],
    "media": []
  }
}
```

**Réponse audio :** la référence est facultative; l’enregistrement produit par l’apprenant est temporaire et n’est ni stocké dans la carte ni transmis dans `review_logs`/`sync_delta`.

```json
{
  "card_type": "audio",
  "front_json": { "schema_version": 1, "text": "Prononcez 'bonjour'.", "html": "Prononcez 'bonjour'.", "media": [] },
  "back_json": { "schema_version": 1, "text": "bonjour", "html": "bonjour", "media": ["<sha256>.mp3"] }
}
```

**Dessin :** l’image de référence est facultative; les tracés de révision restent temporaires sur l’appareil.

```json
{
  "card_type": "drawing",
  "front_json": { "schema_version": 1, "text": "Dessinez un triangle rectangle.", "html": "Dessinez un triangle rectangle.", "media": [] },
  "back_json": { "schema_version": 1, "text": "Comparer avec le modèle.", "html": "Comparer avec le modèle.", "media": ["<sha256>.png"] }
}
```

### `POST /rest/v1/card_flags` (Signaler une carte erronée)

```json
{
  "card_id": "123e4567-e89b-12d3-a456-426614174000",
  "user_id": "770e8400-e29b-41d4-a716-446655440111",
  "reason": "Faute d'orthographe sur la réponse"
}

```

---

## 5. Stockage des Médias & Import `.apkg`

* **Upload média :** `POST /storage/v1/object/card-media/<sha256>.<ext>` (avec `x-upsert: true`).
* **Lecture publique média :** `GET /storage/v1/object/public/card-media/<sha256>.<ext>`.
* **Endpoint Backend Python (Import `.apkg`) :** `POST /api/v1/decks/{deck_id}/import-apkg` (`multipart/form-data` avec champ `file: .apkg`).
  - JWT Supabase requis ; seuls le propriétaire et les éditeurs du paquet peuvent importer.
  - Les médias sont dédupliqués par SHA-256 ; une référence déjà présente dans `card-media` n'est pas ré-uploader.
* **Réponse `200 OK` :**
```json
{
  "deck_id": "550e8400-e29b-41d4-a716-446655440000",
  "cards_imported": 10,
  "cards_updated": 0,
  "media_uploaded": 2
}

```

## 6. Correspondance SQL, DTO Kotlin et Room

| Table SQL | DTO Kotlin / usage client | Entité Room |
| --- | --- | --- |
| `profiles` | `LeaderboardEntry` expose `username` et `avatar_url` ; l’identité vient de Supabase Auth (`AuthUserDto`) | Non persistée localement |
| `decks` | `DeckDto` | `DeckEntity` |
| `deck_members` | `DeckMemberDto` (`joined_at` obligatoire) | `DeckMemberEntity` |
| `cards` | `CardDto` (`author_id` et `anki_note_guid` nullables ; JSONB en objets ; tags en liste) | `CardEntity` |
| `card_flags` | `CardFlagRequest` pour l’insertion ; `created_at` est géré par PostgreSQL | Non persistée localement |
| `user_card_states` | `UserCardStateDto` à l’envoi et `RemoteStateDto` à la réception ; `last_reviewed_at` est nullable | `UserCardStateEntity` |
| `review_logs` | `ReviewDto` ; l’utilisateur et le paquet sont injectés par `sync_delta`, `synced_at` est géré côté serveur | `ReviewLogEntity` (`sync_status` est un champ local) |

| RPC | DTO Kotlin / notes |
| --- | --- |
| `get_global_leaderboard` | `GlobalLeaderboardEntry` ; tous les champs de réponse restent en `snake_case` |
| `get_decks_catalog` | `CatalogDeckDto` ; le compteur de cartes couvre les cartes `active` |
| `join_deck_from_catalog` | `p_deck_id` UUID ; retour booléen, jointure `member` idempotente |

Les RPC de l’application sont `sync_delta` (`SyncDeltaRequest` / `SyncDeltaResponse`), `get_deck_leaderboard` (`LeaderboardEntry`), `get_global_leaderboard` (`GlobalLeaderboardEntry`), `get_decks_catalog` (`CatalogDeckDto`) et `join_deck_from_catalog`. `sync_push_reviews` et `sync_pull_delta` sont des fonctions auxiliaires appelées par `sync_delta` sous `SECURITY DEFINER` ; elles ne sont pas directement exécutables par `anon`, `authenticated` ou `service_role` et ne constituent pas des endpoints Android.

La suppression d’une ligne dans `deck_members` permet à l’utilisateur connecté de quitter un paquet. La suppression d’un paquet via `DELETE /rest/v1/decks?id=eq.{deck_id}` est réservée à son propriétaire.
