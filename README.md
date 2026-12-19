# Salawat

A lightweight self-hosted prayer competition app for siblings:
- **Backend (`backend/`)**: Single-binary Rust server (`axum` + `rusqlite` SQLite + `salah` astronomical prayer times + Google ID token verification).
- **Android (`android/`)**: Native Kotlin + Jetpack Compose (Material 3) app with Sign in with Google, group creation, deep-link invites, "Prayed Now" + manual honor-system time logging, monthly leaderboard, and admin scoring configuration.

---

## What Is Implemented in v1

- **Groups & Invites**: Any user can start a group (and automatically competes in it as `admin`), generate shareable invite links (`https://<host>/join/<code>` + `salawat://join?code=...&server=...`), and invite other devices.
- **Prayer Time Windows (Per Participant)**: Self-hosted astronomical calculation via `salah` using each participant's own coordinates, IANA timezone, calculation method, and Asr madhab (with automatic fallback to the group's default location so family members in the same city need zero extra setup, while members in another city like Warsaw vs. Amman can set their own location in **Group → My Prayer Location & Times**). Windows cover `Fajr`→`Sunrise`, `Dhuhr`→`Asr`, `Asr`→`Maghrib`, `Maghrib`→`Isha`, and `Isha`→next `Fajr`.
- **Configurable Scoring**: Admin can configure per-prayer `max_points`, `min_points`, `grace_minutes`, `late_points`, and decay curve (`Linear`, `Power`, `Stepped` tiers, or `Flat`) directly in the app.
- **Prayer Logging**: 1-tap **"Prayed Now"** or honor-system **"Earlier Time"** picker (plus editing or deleting logs).
- **Monthly Leaderboard**: Ranks all group members (including the admin) by total points for the selected month, highlighting the current leader / completed-month winner.

### Intentionally Lightweight / Placeholder Decisions for v1
- **Google Sign-In + Dev Auth Placeholder**: `GOOGLE_CLIENT_ID` (backend) and `GOOGLE_WEB_CLIENT_ID` (Android) default to empty placeholders. `ALLOW_DEV_AUTH=true` in `backend/.env.example` provides a quick testing sign-in until you add your Google Cloud OAuth Client IDs, then set `ALLOW_DEV_AUTH=false`.
- **Cleartext HTTP Allowed in Debug/Self-Hosted LAN Config**: `android/app/src/main/res/xml/network_security_config.xml` allows `http://` for local LAN / emulator testing (`http://10.0.2.2:8080`). Tighten to HTTPS once your server is behind TLS (e.g., Caddy/Nginx).
- **Custom Deep Link (`salawat://join`) + Web Landing (`/join/{code}`)**: HTTPS Android App Links (`autoVerify`) are left commented in `AndroidManifest.xml` until you have your own domain and `assetlinks.json`.

---

## 1. Running the Rust Backend

### Option A: Cargo (native binary)
```bash
cd backend
cp .env.example .env
cargo run --release
```
Run backend tests:
```bash
cd backend
cargo test
```

### Option B: Docker (tiny multi-stage image)
```bash
cd backend
docker build -t salawat-backend .
docker run -d \
  --name salawat \
  -p 8080:8080 \
  -v salawat_data:/data \
  -e PUBLIC_BASE_URL=http://YOUR_SERVER_IP:8080 \
  -e ALLOW_DEV_AUTH=true \
  salawat-backend
```

### Environment Variables (`backend/.env`)
| Variable | Default | Description |
|---|---|---|
| `HOST` | `0.0.0.0` | Listen address |
| `PORT` | `8080` | Listen port |
| `DB_PATH` | `./data/salawat.db` | SQLite file path |
| `PUBLIC_BASE_URL` | `http://localhost:8080` | Public URL used in generated invite links |
| `GOOGLE_CLIENT_ID` | *(empty)* | Google Cloud OAuth 2.0 **Web** Client ID |
| `ALLOW_DEV_AUTH` | `false` (`true` in `.env.example`) | Enables `/api/auth/dev` testing login |

---

## 2. Setting Up Sign in with Google

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create/select a project.
2. Configure the **OAuth consent screen** (External, add your siblings as test users while in Testing mode).
3. Create two OAuth 2.0 Client IDs under **APIs & Services → Credentials**:
   - **Web application**: Copy its Client ID.
     - Put it in `backend/.env` as `GOOGLE_CLIENT_ID=...` (and set `ALLOW_DEV_AUTH=false` for production).
     - Put it in `android/local.properties` as `GOOGLE_WEB_CLIENT_ID=...`.
   - **Android**: Set package name `com.salawat.app` and your signing key's SHA-1 fingerprint (from `gradlew signingReport` or Android Studio).
4. Rebuild the Android app so `BuildConfig.GOOGLE_WEB_CLIENT_ID` picks up the Client ID.

---

## 3. Building & Testing the Android App

Create `android/local.properties` (optional overrides):
```properties
sdk.dir=C:\\Users\\<You>\\AppData\\Local\\Android\\Sdk
DEFAULT_SERVER_URL=http://10.0.2.2:8080
GOOGLE_WEB_CLIENT_ID=
```

Build debug APK and run JVM unit tests:
```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```
The APK is output to `android/app/build/outputs/apk/debug/app-debug.apk`.

Test an invite deep link on a connected device or emulator:
```powershell
adb shell am start -a android.intent.action.VIEW -d "salawat://join?code=YOURCODE&server=http%3A%2F%2F10.0.2.2%3A8080"
```
