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
- **Optional Marketplace & Store APIs**: Defined in `.env.example` and injected via `BuildConfig` using the Secrets Gradle Plugin (configure via the **Secrets** panel in AI Studio):
  - `SHOPIFY_STORE_DOMAIN`, `SHOPIFY_ACCESS_TOKEN`
  - `EBAY_OAUTH_TOKEN` (plus optional `EBAY_MERCHANT_LOCATION_KEY`, `EBAY_FULFILLMENT_POLICY_ID`, `EBAY_PAYMENT_POLICY_ID`, `EBAY_RETURN_POLICY_ID`)
  - `TCGPLAYER_BEARER_TOKEN`, `TCGPLAYER_STORE_KEY`
  - `MERCARI_ACCESS_TOKEN`
  - `FACEBOOK_ACCESS_TOKEN`, `FACEBOOK_CATALOG_ID`

## Verification

- **Unit & Robolectric Tests**:
  ```bash
  gradle :app:testDebugUnitTest
  ```
- **Firestore Security Rules Tests** (against Firestore emulator on `127.0.0.1:8085`):
  ```bash
  node --test firestore.test.js
  ```
