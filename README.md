# CardSync

**CardSync** is a Kotlin & Jetpack Compose Android application for trading card and sports card inventory management, studio photo framing, AI card recognition, automated daily market valuation, and multi-platform cross-listing.

## Key Features

- **On-Device Studio Framing**: Captures or picks card photos via zero-permission `TakePicture` (`FileProvider`) and Android Photo Picker (`PickVisualMedia`), detects card boundaries, enforces 5:7 proportions, and centers the card on a pure `#FFFFFF` white studio canvas (`CardImageProcessor`).
- **AI Card Recognition**: Uses **Firebase AI Logic** (`gemini-3.8-flash` with App Check) to identify player/character name, set, release year, card number, condition, and inventory tags, generating standardized descriptions in the format:
  `<Player or Character> <Year> <Set> edition in <Condition> condition`.
- **Daily Market Valuation & Growth Charts**:
  - **TCG Cards**: Computes the median sale price from the last **5 eBay + 5 TCGPlayer** sold transactions (10 combined).
  - **Sports Cards**: Computes the median sale price from the last **10 eBay** sold transactions.
  - Persists daily `PriceSnapshot` history in Cloud Firestore and renders historical growth charts (`PriceGrowthChart`).
  - Schedules background daily sync via WorkManager (`DailyPriceSyncWorker`).
- **12-Platform Cross-Listing & Spreadsheet Inventory**:
  - Supports Shopify Store import/sync plus cross-listing workflows for Shopify, eBay, TCGPlayer, Mercari, OfferUp, Facebook Marketplace, Whatnot, StockX, COMC, MySlabs, Cardmarket, and Alt.
  - Virtualized spreadsheet table (`InventorySpreadsheetScreen`) with tag, category, platform, search, sorting, and CSV export (`CsvAndShareExporter`).
- **Cloud Persistence & Auth**: User-scoped Cloud Firestore database (`users/{userId}/cards`, `priceHistory`, `crossListings`) authenticated via Google Sign-In (`CredentialManager` + Firebase Auth) and protected by zero-trust `firestore.rules`.

## Configuration & Secrets

- **Firebase AI Logic, Auth & Firestore**: Configured via `app/google-services.json`, `app/src/main/res/values/firebase_applet_config.xml`, and Firebase App Check (`AppCheckInitializer`). No `GEMINI_API_KEY` is required.
- **Never commit** `app/google-services.json`, `.env`, keystores, or API keys. These files are gitignored.
- If `app/google-services.json` is missing, Gradle still builds with a warning. The app shows a configuration screen instead of crashing, and Google Sign-In stays disabled until a real file is added.
- Firestore uses the named database in `firebase.json` / `firebase_applet_config.xml` (`ai-studio-android-cardsync-ad6cd4c4-1d07-489d-b545-143768ebb608`), not `(default)`.
- **Optional Marketplace & Store APIs**: Defined in `.env.example` and injected via `BuildConfig` using the Secrets Gradle Plugin (configure via the **Secrets** panel in AI Studio):
  - `SHOPIFY_STORE_DOMAIN`, `SHOPIFY_ACCESS_TOKEN`
  - `EBAY_OAUTH_TOKEN` plus `EBAY_MERCHANT_LOCATION_KEY`, `EBAY_FULFILLMENT_POLICY_ID`, `EBAY_PAYMENT_POLICY_ID`, and `EBAY_RETURN_POLICY_ID` for 1-click eBay offers
  - `TCGPLAYER_BEARER_TOKEN`, `TCGPLAYER_STORE_KEY`
  - `MERCARI_ACCESS_TOKEN`
  - `FACEBOOK_ACCESS_TOKEN`, `FACEBOOK_CATALOG_ID`
- Release signing uses `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`, and optional `KEY_ALIAS`. If those are absent, release builds fall back to the debug keystore so CI can still assemble.

## Manual setup

1. Download the Android `google-services.json` for application id `com.aistudio.cardsync.vrmqkp` and place it at `app/google-services.json`.
2. Enable Google Sign-In, Cloud Firestore (named database above), Firebase AI Logic, and App Check in the Firebase console.
3. Register an App Check debug token for local debug builds, or configure reCAPTCHA Enterprise / Play Integrity for release.
4. Copy `.env.example` to `.env` only on your machine if you want marketplace API access.
5. For Play Store release builds, provide the upload keystore through the environment variables above. Do not commit the keystore.

## Verification

- **Unit & Robolectric Tests**:
  ```bash
  ./gradlew :app:testDebugUnitTest
  ```
- **Compile, lint, and assemble**:
  ```bash
  ./gradlew :app:compileDebugKotlin :app:lintDebug :app:assembleDebug :app:assembleRelease
  ```
- **Firestore Security Rules Tests** (against Firestore emulator on `127.0.0.1:8085`):
  ```bash
  node --test firestore.test.js
  ```
