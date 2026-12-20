# Salawat

A lightweight self-hosted prayer competition app for siblings:
- **Backend (`backend/`)**: Single-binary Rust server (`axum` + `rusqlite` SQLite + `salah` & Jordan Awqaf astronomical prayer times + modular built-in Google & OIDC/OAuth2 JWKS/introspection auth + static PWA hosting).
- **PWA (`web/`)**: Installable React + TypeScript Progressive Web App built with **iPhone and iPad** specifically in mind — standalone Home Screen install, iOS safe areas & light/dark startup splash screens, adaptive iPad sidebar & multi-column dashboard/split-view, offline schedule caching, DiceBear Avatar Studio, and dynamic server-driven auth (built-in Google Sign-In or external OIDC PKCE / iOS standalone PWA handoff).
- **Android (`android/`)**: Native Kotlin + Jetpack Compose (Material 3) app with dynamic server-driven authentication (built-in Google Sign-In or external OIDC Custom Tabs PKCE / native flows), group creation, deep-link invites, "Prayed Now" + manual honor-system time logging, monthly leaderboard, DiceBear avatars, and admin scoring configuration.

---

## What Is Implemented

- **Personal Daily Prayers (Today Tab)**: Track and log all five daily prayers per user — even without joining any group — with 1-tap **"Prayed Now"** or honor-system **"Earlier Time"** logging, log editing/deletion, live countdowns, and `On Time` / `Late` indicators. Each prayer is logged once and automatically counts across every group you belong to.
- **Prayer Time Windows (Per User)**: Self-hosted astronomical calculation via `salah` (plus official Jordan Ministry of Awqaf parameters) using your own coordinates, IANA timezone, calculation method, and Asr madhab (configured right from Today on first launch or anytime in **Settings → My Prayer Location & Times**). Windows cover `Fajr`→`Sunrise`, `Dhuhr`→`Asr`, `Asr`→`Maghrib`, `Maghrib`→`Isha`, and `Isha`→next `Fajr`.
- **Groups, Invites & Monthly Leaderboard**: Create or join groups right from the **Leaderboard** tab, switch between groups with the Leaderboard **Switch Group** control, and open **Group & Admin Settings** directly from the Leaderboard tab to manage members, group name/timezone, shareable invite links (`https://<host>/join/<code>` + `salawat://join?code=...&server=...`), and scoring rules. When `STATIC_DIR` is enabled, `/join/<code>` opens directly in the PWA with a group preview and one-tap join flow (plus an Android deep-link option).
- **Configurable Per-Group Scoring**: Each group's admin configures per-prayer `max_points`, `min_points`, `grace_minutes`, `late_points`, and decay curve (`Linear`, `Power`, `Stepped` tiers, or `Flat`) with live previews. Group leaderboards dynamically score every member's personal prayer logs for the selected month under that group's rules, ranking all members (including admins) and highlighting the current leader / completed-month winner.
- **Prayer-End Reminder Notifications**: Configurable per-user reminder alerts (`1–120` minutes before a prayer window closes, with presets and custom input in **Settings**) that work with 0 or more groups and notify only for unlogged prayers — delivered via local scheduled `AlarmManager` alarms on Android (with offline 7-day rolling schedule & reboot/timezone rescheduling) and RFC 8291/8292 encrypted Web Push on iPhone/iPad Home Screen PWAs and desktop browsers (with automatic VAPID key generation and zero extra configuration).
- **App Settings Tab**: Dedicated solely to your personal app settings — profile & DiceBear avatar, prayer location & calculation method, prayer reminders, theme appearance, home screen widgets (Android) / PWA install, and account sign-out.
- **Modular Authentication (Built-in Google or OIDC/OAuth2 PKCE)**: Works out of the box with built-in Google Sign-In (`AUTH_MODE=builtin`), or plugs into any external OIDC/OAuth2 provider (Keycloak, Authentik, Authelia, Auth0, Pocket ID, Zitadel, or a custom auth service via `ES256`/`RS256` JWKS or `/internal/verify` introspection) with zero code changes via `backend/.env`. Both Web/PWA and Android read `GET /api/config` dynamically and support zero-data-loss account linking for existing users. See [`docs/AUTH_ARCHITECTURE.md`](docs/AUTH_ARCHITECTURE.md).
- **iPhone, iPad & Cross-Platform PWA**:
  - Full-bleed standalone experience with `viewport-fit=cover` safe-area handling, frosted navigation bars, and generated light/dark Apple startup splash screens for modern iPhones and iPads (portrait & landscape).
  - Adaptive layouts: iPhone bottom tab bar & bottom sheets; iPad & desktop persistent sidebar rail, multi-column Today dashboard, and split-view leaderboard/settings.
  - Service Worker app-shell precaching, avatar caching, and local offline schedule/leaderboard read cache with prompt-to-update reloads.
  - **DiceBear Avatar Studio**: Customize and sync DiceBear 9.x avatars across PWA and Android.
  - **iOS Standalone Google OAuth Handoff**: Solves `SFSafariViewController` storage isolation on iOS/iPadOS Home Screen PWAs without requiring a `GOOGLE_CLIENT_SECRET`.

### Lightweight Self-Hosted Notes
- **Modular Auth + Dev Auth Placeholder**: `backend/.env.example` includes 3 ready-to-uncomment authentication profiles: built-in Google Sign-In (default), standard OIDC/OAuth2 PKCE providers, and custom external auth services. `ALLOW_DEV_AUTH=true` in `backend/.env.example` provides a quick local testing sign-in until you configure your auth provider, then set `ALLOW_DEV_AUTH=false`. See [`docs/AUTH_ARCHITECTURE.md`](docs/AUTH_ARCHITECTURE.md).
- **Cleartext HTTP Allowed in Debug/Self-Hosted LAN Config**: `android/app/src/main/res/xml/network_security_config.xml` allows `http://` for local LAN / emulator testing (`http://10.0.2.2:8080`). For iOS/iPadOS PWA installation, Service Workers, and OAuth/Google Sign-In, serve behind HTTPS (e.g., Caddy, Nginx, or Cloudflare Tunnel).
- **Custom Deep Links (`salawat://join`, `salawat://auth/callback`, `com.salawat.app://auth/callback`) + Web Invite Route (`/join/{code}`)**: HTTPS Android App Links (`autoVerify`) are left commented in `AndroidManifest.xml` until you configure `assetlinks.json` for your domain.

---

## 1. Running the Rust Backend (with Optional PWA Hosting)

### Option A: Docker (Recommended — Backend + PWA in One Image)
Build and run from the **repository root** using the 3-stage `Dockerfile` (compiles `web/` with Node, builds `backend/` with Rust, and serves both from a tiny Debian slim image with `STATIC_DIR=/app/static`):
```bash
docker build -t salawat .
docker run -d \
  --name salawat \
  -p 8080:8080 \
  -v salawat_data:/data \
  -e PUBLIC_BASE_URL=https://your-domain.example \
  -e GOOGLE_CLIENT_ID=your-web-client-id.apps.googleusercontent.com \
  -e ALLOW_DEV_AUTH=false \
  salawat
```
*(Need an API-only image without the PWA? `backend/Dockerfile` remains available for backend-only builds from `backend/`.)*

### Option B: Separate Subdomain Deployment (Docker on VPS)
Host the Rust API backend and the standalone Salawat PWA in two separate Docker containers behind your reverse proxy (e.g., Caddy, Nginx, or Traefik) — for example, backend API on `https://hudhud.znajjar.dev` and PWA on `https://salawat.znajjar.dev`:

1. **Backend API container (`backend/Dockerfile`)** — runs API-only (`STATIC_DIR` unset) with `PWA_BASE_URL` pointing both generated invite links (`web_link` and `app_link`) and `/join/{code}` web buttons to your PWA subdomain:
   ```bash
   docker build -t salawat-backend ./backend
   docker run -d \
     --name salawat-backend \
     -p 127.0.0.1:8080:8080 \
     -v salawat_data:/data \
     -e PUBLIC_BASE_URL=https://hudhud.znajjar.dev \
     -e PWA_BASE_URL=https://salawat.znajjar.dev \
     -e GOOGLE_CLIENT_ID=your-web-client-id.apps.googleusercontent.com \
     -e ALLOW_DEV_AUTH=false \
     salawat-backend
   ```
   Proxy `https://hudhud.znajjar.dev` → `127.0.0.1:8080`.

2. **Standalone PWA container (`web/Dockerfile`)** — serves the built SPA via Nginx on container port `80` and injects `API_BASE_URL` at container startup (into `/config.js`, no rebuild required to change the backend URL):
   ```bash
   docker build -t salawat-web ./web
   docker run -d \
     --name salawat-web \
     -p 127.0.0.1:8081:80 \
     -e API_BASE_URL=https://hudhud.znajjar.dev \
     salawat-web
   ```
   Proxy `https://salawat.znajjar.dev` → `127.0.0.1:8081` (container port `80`).

3. **Google Cloud Console**: add `https://salawat.znajjar.dev` to **Authorized JavaScript origins** and `https://salawat.znajjar.dev/auth/callback` to **Authorized redirect URIs** (see Section 2 below).

### Option C: Cargo (native binary)
```bash
cd backend
cp .env.example .env
# Optional: set STATIC_DIR=../web/dist after building the PWA
cargo run --release
```
Run backend tests:
```bash
cd backend
cargo test
```

### Environment Variables (`backend/.env`)
| Variable | Default | Description |
|---|---|---|
| `HOST` | `0.0.0.0` | Listen address |
| `PORT` | `8080` | Listen port |
| `DB_PATH` | `./data/salawat.db` | SQLite file path |
| `PUBLIC_BASE_URL` | `http://localhost:8080` | Public URL of the backend API (also used as the fallback for generated invite links when `PWA_BASE_URL` is unset) |
| `PWA_BASE_URL` | *(unset)* | Optional public URL of a standalone PWA hosted on a separate subdomain/origin (e.g. `https://salawat.znajjar.dev`). When set, both generated invite links (`web_link` and `app_link`) and fallback `/join/{code}` web buttons point here instead of `PUBLIC_BASE_URL`. |
| `GOOGLE_CLIENT_ID` | *(empty)* | Google Cloud OAuth 2.0 **Web** Client ID (also exposed via `GET /api/config` for the PWA) |
| `ALLOW_DEV_AUTH` | `false` (`true` in `.env.example`) | Enables `/api/auth/dev` testing login |
| `STATIC_DIR` | *(unset)* | Optional path to the built PWA static bundle (`../web/dist` locally, `/app/static` in Docker). When unset, runs API-only + HTML `/join/{code}` landing page. |
| `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` | *(auto-generated)* | Optional base64url P-256 VAPID keypair for Web Push prayer reminders. Automatically generated and persisted in SQLite if omitted. |
| `VAPID_SUBJECT` | *(`PWA_BASE_URL` / `mailto:notifications@salawat.app`)* | Optional VAPID `sub` contact URI (`mailto:` or `https://`). |
| `AUTH_MODE` | `auto` | `auto` \| `builtin` \| `oidc`. Uses `oidc` when `AUTH_ISSUER` or `AUTH_VERIFY_URL` is set, else `builtin` Google auth. |
| `AUTH_VERIFY_MODE` | `auto` | `auto` \| `jwks` (`ES256`/`RS256` local verification) \| `introspect` (`GET AUTH_VERIFY_URL`). |
| `AUTH_ISSUER`, `AUTH_JWKS_URL`, `AUTH_INTERNAL_URL`, `AUTH_AUDIENCES`, `AUTH_WEB_CLIENT_ID`, `AUTH_ANDROID_CLIENT_ID`, `AUTH_*` | *(unset)* | Modular OIDC/OAuth2 provider configuration advertised via `GET /api/config` (except backend-only `AUTH_INTERNAL_URL`). See [`backend/.env.example`](backend/.env.example) for all 3 ready-to-uncomment profiles and [`docs/AUTH_ARCHITECTURE.md`](docs/AUTH_ARCHITECTURE.md) for the complete reference table. |

---

## 2. Setting Up Authentication

Salawat supports both **Built-in Google Sign-In** (default self-hoster mode) and **External OIDC / OAuth2 PKCE Providers** (Keycloak, Authentik, Authelia, Auth0, Pocket ID, Zitadel, or custom auth services). Both Web/PWA and Android adapt dynamically from `GET /api/config` with no client rebuilds required.

### Option A: Built-in Sign in with Google (Default)

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create/select a project.
2. Configure the **OAuth consent screen** (External, add your siblings as test users while in Testing mode).
3. Create OAuth 2.0 Client IDs under **APIs & Services → Credentials**:
   - **Web application** *(shared by the Backend, PWA, and Android token audience)*:
     - Add **Authorized JavaScript origins**:
       - `https://<your-pwa-domain>` *(e.g. `https://salawat.znajjar.dev` when hosting the PWA on a separate subdomain, or your combined domain if self-hosted together)*
       - `http://localhost:5173` *(optional, for local Vite PWA dev)*
     - Add **Authorized redirect URIs**:
       - `https://<your-pwa-domain>/auth/callback` *(e.g. `https://salawat.znajjar.dev/auth/callback` — required for iOS/iPadOS Home Screen standalone sign-in handoff and redirect fallback)*
       - `http://localhost:5173/auth/callback` *(optional, for local Vite PWA dev)*
     - Copy its Client ID:
       - Put it in `backend/.env` as `GOOGLE_CLIENT_ID=...` (and set `ALLOW_DEV_AUTH=false` for production). Both the PWA and Android read this public Client ID dynamically from `GET /api/config` on the backend (`API_BASE_URL`) — no client rebuild needed.
       - Optionally put it in `android/local.properties` as `GOOGLE_WEB_CLIENT_ID=...` as a build-time fallback.
   - **Android** *(only needed for the native Android app)*: Set package name `com.salawat.app` and your signing key's SHA-1 fingerprint (from `gradlew signingReport` or Android Studio).

### Option B: External OIDC / OAuth2 PKCE Provider (Zero Code Changes)

1. Copy `backend/.env.example` to `backend/.env` and uncomment **Profile 2** (standard OIDC provider like Keycloak, Authentik, Authelia, Auth0, Pocket ID, or Zitadel) or **Profile 3** (custom external auth service with JWKS or `/internal/verify` introspection, optional iOS PWA handoff at `{base}/api/handoff`, cookie SSO, and native Android endpoints).
2. Register two public PKCE (`S256`) clients in your identity provider:
   - **Web/PWA (`AUTH_WEB_CLIENT_ID`)**: redirect URI `https://<your-pwa-domain>/auth/callback` (and `http://localhost:5173/auth/callback` for local dev).
   - **Android (`AUTH_ANDROID_CLIENT_ID`)**: redirect URI `salawat://auth/callback` (and optionally `com.salawat.app://auth/callback`).
3. Keep `GOOGLE_CLIENT_ID` configured during migration if you have existing users on older Android APKs — existing sessions and user accounts (prayer logs, groups, custom display names, and DiceBear avatars) are preserved automatically via 4-step user linking.

For complete environment variable tables, provider examples (Keycloak, Authentik, Auth0, Pocket ID), zero-data-loss migration rules, and instructions for writing custom auth providers across Rust, TypeScript, and Kotlin, see [`docs/AUTH_ARCHITECTURE.md`](docs/AUTH_ARCHITECTURE.md).

---

## 3. Building & Testing the Android App

Create `android/local.properties` (optional build-time overrides read via `propOrDefault(...)` in `android/app/build.gradle.kts`):
```properties
sdk.dir=C:\\Users\\<You>\\AppData\\Local\\Android\\Sdk
DEFAULT_SERVER_URL=http://10.0.2.2:8080
GOOGLE_WEB_CLIENT_ID=
```
*(At runtime, Android automatically prefers `auth.google_client_id` / `google_client_id` from `GET /api/config` when available, falling back to `BuildConfig.GOOGLE_WEB_CLIENT_ID`. OAuth2 browser PKCE redirects use `salawat://auth/callback` or `com.salawat.app://auth/callback`.)*

Build debug APK and run JVM unit tests:
```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```
The APK is output to `android/app/build/outputs/apk/debug/app-debug.apk`.

Test invite or OAuth2 callback deep links on a connected device or emulator:
```powershell
adb shell am start -a android.intent.action.VIEW -d "salawat://join?code=YOURCODE&server=http%3A%2F%2F10.0.2.2%3A8080"
adb shell am start -a android.intent.action.VIEW -d "salawat://auth/callback?code=TESTCODE&state=TESTSTATE"
```

---

## 4. Running & Installing the PWA (`web/`)

### Local Development & Testing
Requires Node.js 20+. The Vite dev server runs on `http://localhost:5173` and proxies `/api` requests to `http://localhost:8080` (override with `VITE_API_PROXY_TARGET`):
```bash
cd web
npm ci
npm run dev      # Start Vite dev server (proxies /api -> backend)
npm run test     # Run Vitest unit & domain logic tests
npm run build    # Type-check & build production PWA into web/dist/
```
To test the built PWA served directly by the Rust backend locally, set `STATIC_DIR=../web/dist` in `backend/.env` and start the backend. All authentication settings load dynamically from `${API_BASE_URL}/api/config` at runtime with no frontend rebuild required.

> **HTTPS Requirement on iOS / iPadOS**: Service Workers, Home Screen PWA updates, Geolocation, and Google Sign-In require a **secure context** (`https://` in production or `http://localhost` during desktop dev). Opening a plain LAN `http://192.168.x.x:8080` URL on iPhone/iPad disables Service Workers and Google Sign-In.

### Installing on iPhone & iPad (Add to Home Screen)
1. Open your HTTPS Salawat URL in **Safari** on iPhone or iPad.
2. Tap the **Share** button (bottom toolbar on iPhone; top-right toolbar on iPad).
3. Scroll down and tap **Add to Home Screen**, then tap **Add**.
4. Launch **Salawat** from your Home Screen icon for the full-screen standalone app experience (safe-area layout, light/dark splash screens, offline schedule caching, and guided Google Sign-In handoff).
