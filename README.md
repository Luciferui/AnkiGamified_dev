# AnkiGamified

Application Android de révision FSRS, collaborative et offline-first, avec synchronisation Supabase et import de paquets Anki `.apkg`.

## Configuration

Depuis la racine du dépôt, créez le fichier local `.env` :

```powershell
Copy-Item .env.example .env
notepad .env
```

Remplacez les valeurs de démonstration par les clés de votre projet Supabase. `DATABASE_URL` doit contenir le mot de passe de la base, encodé pour une URL. `.env` est ignoré par Git. L’application Android lit `SUPABASE_URL` et `SUPABASE_ANON_KEY` depuis ce fichier pendant la compilation ; le backend lit également `SUPABASE_SERVICE_ROLE_KEY` et `DATABASE_URL` au démarrage.

## Déployer les migrations Supabase

Installez la CLI Supabase, puis exécutez depuis la racine du dépôt. La liaison demande le mot de passe de la base si nécessaire. Vérifiez la cible et le plan avant de confirmer l’application des migrations :

```powershell
supabase --workdir backend login
supabase --workdir backend link --project-ref qgsrqhjqfwhjswfqbmgf
supabase --workdir backend migration list --remote
supabase --workdir backend db push --dry-run --remote
supabase --workdir backend db push --remote
```

Les migrations créent le schéma, les RPC exposées, les politiques RLS et le bucket public `card-media`. Les fichiers utilisent le format de version horodaté Supabase. Les clés de service et le mot de passe PostgreSQL ne doivent jamais être ajoutés au dépôt.

## Lancer l’API backend

Python 3.11 ou plus récent est requis.

```powershell
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r backend/requirements.txt
uvicorn backend.app.main:app --host 127.0.0.1 --port 8000
```

L’import `.apkg` est disponible à `POST /api/v1/decks/{deck_id}/import-apkg`. Il requiert un JWT Supabase valide et le rôle propriétaire ou éditeur du paquet.

## Vérifications backend

```powershell
pytest -v
```

Les tests PostgreSQL appliquent les migrations et insèrent des données temporaires. Ils sont ignorés si `DATABASE_URL` pointe vers le projet Supabase de production. Pour les exécuter, configurez une base locale ou de test isolée avec `ANKI_TEST_DATABASE_URL` dans la session PowerShell :

```powershell
$env:ANKI_TEST_DATABASE_URL = "postgresql://postgres:postgres@127.0.0.1:54322/postgres"
pytest -v
Remove-Item Env:ANKI_TEST_DATABASE_URL
```

## Vérifications Android et APK debug

Depuis la racine :

```powershell
Set-Location android
.\gradlew.bat testDebugUnitTest :core:anki-parser:test :core:domain:test
.\gradlew.bat assembleDebug
Test-Path .\app\build\outputs\apk\debug\app-debug.apk
Set-Location ..
```

Équivalent Bash :

```bash
cd android
./gradlew testDebugUnitTest :core:anki-parser:test :core:domain:test
./gradlew assembleDebug
test -f app/build/outputs/apk/debug/app-debug.apk
cd ..
```

## Installer l’APK sur un appareil Android

Activez le débogage USB, connectez l’appareil, puis vérifiez qu’il est visible avec `adb devices`. Depuis la racine du dépôt :

```powershell
adb install -r android\app\build\outputs\apk\debug\app-debug.apk
```

La même commande fonctionne dans Bash en remplaçant les séparateurs par `/` :

```bash
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```
