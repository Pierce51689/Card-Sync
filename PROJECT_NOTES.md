# CardSync — Project Notes

## Overview
- **App Name:** CardSync
- **Package / Application ID:** `com.aistudio.cardsync.vrmqkp` (namespace `com.example`)
- **Stack:** Kotlin, Jetpack Compose (Material 3), Firebase Auth (Google Sign-In via Credential Manager), Cloud Firestore, Firebase AI Logic (`gemini-4-hydrogen` primary, `gemini-3.5-flash-lite` fallback — **do not change model strings**)
- **Metadata:** `metadata.json` preserves `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` and matches `app_name` (`CardSync`).

## Key Constraints
- Do not modify AI model strings, `applicationId`, `namespace`, `versionCode`, `compileSdk`/`targetSdk`, `signingConfigs`, `debug.keystore`, or pinned Gradle/AGP/library versions without explicit need.
- Never hardcode API keys or marketplace credentials in client code; configure them in **AI Studio → Secrets** (read via `BuildConfig`).

## Completed Work
- **Firestore & Security:**
  - Hardened `firestore.rules` (owner checks on update/delete across user collections, `cardId` validation on `crossListings` creates) and deployed rules.
  - Updated `firestore.indexes.json` (`__name__ DESC` tie-breaker on `crossListings` `(cardId ASC, updatedAt DESC)`).
  - Updated `CardRepository.kt` with tie-breaker ordering, transactional daily price snapshot upserts, and transactional cross-listing batch writes.
  - Added pagination and server-side `count()` in `CardSyncViewModel.kt` and `SpreadsheetViewModel.kt`; scoped `crossListingsState` collection to the Spreadsheet and Platforms tabs.
- **Networking, JSON & Marketplace Reliability:**
  - Enabled lenient JSON parsing (`JsonReader.setLenient(true)`) across Retrofit marketplace clients via `MoshiConverterFactory.create(moshi).asLenient()`. (Note: Moshi lenient mode still rejects trailing commas and full HTML error pages.)
  - Hardened `MarketplaceCrossListService.kt` with user-friendly errors for `JsonEncodingException`, `JsonDataException`, and HTTP `401`/`403` (expired token), `404`, `429`, and `5xx`.
  - Blocked publishing cards with missing/zero price or `0` (out-of-stock) quantity; blocked blank eBay/Shopify listing IDs from reporting false success; normalized `SHOPIFY_STORE_DOMAIN` case-insensitively and stripped trailing paths; omitted `Year Manufactured` when `<= 0`; clamped integer conversions.
  - Wrapped `android.util.Log` calls in `MarketplaceCrossListService.kt` so error paths run cleanly in pure JVM unit tests.
- **Safety, Concurrency & Data Integrity:**
  - Guarded `NaN`/`Infinity` price inputs in `MarketPriceService.kt`, `BatchUploadCoordinator.kt`, `CardSyncViewModel.kt` (also preserving thousands separators like `1,250.00`), `AiAgentActionDispatcher.kt`, and the spreadsheet `DAYS` formula.
  - Fixed `CardSyncViewModel.kt` to report Firestore write failures honestly on price refresh, cross-listing, status updates, global price sync, and Shopify import; wrapped `_isBusyGlobalSync` in `try/finally`; deduplicated Shopify imports; fixed a quote typo in the cross-list summary.
  - Fixed `AiAgentViewModel.kt` job-identity race in `finally` when cancelling/restarting prompts.
  - Blocked AI formula writes to header row `1` and clamped AI-supplied `releaseYear`/`quantity` in `AiAgentActionDispatcher.kt`.
  - Cleaned up cached back-card photos on batch item removal/clear in `BatchUploadCoordinator.kt` and enforced `cacheRoot + File.separator` in `BatchPipelineDeps.kt`.
  - Moved the non-docked AI Dash `BackHandler` in `MainActivity.kt` after underlying screen handlers so Back closes the top-most drawer first.
- **Android Lint & Resources:**
  - Converted 7 `PluralsCandidate` strings in `res/values/strings.xml` to `<plurals>` and switched Kotlin callers to `pluralStringResource`.
  - Moved `img_app_icon_foreground.jpg`, `img_auth_hero.jpg`, and `img_empty_vault.jpg` to `res/drawable-nodpi/`.
  - Regenerated legacy `mipmap-*/ic_launcher.png` icons with rounded corners and transparent outer margins (verified transparent corners and opaque centers).
  - Configured explicit exclusions in `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`.

- **Camera Reliability & iOS Notice:**
  - Added async CameraX `cameraState` error observation and a 6s stream-start timeout in `HighResCardCameraScreen.kt` and `SlabScannerDialog.kt`.
  - Updated `CameraUnavailableOverlay` and slab scanner fallback UI with an explicit iPhone/iPad notice (Android-only app, remote browser preview cannot pass through the iPhone camera, dedicated iOS version on the way), plus Retry Camera, Use System Camera, and Close & Upload / Manual fallback actions.
  - Keyed `PreviewView` and `AndroidView` by `retryAttempt` to prevent stale `STREAMING` sticky `LiveData` events on retry, and gated `DisposableEffect` on unavailable state so `onDispose` immediately unbinds camera hardware on error or timeout.
  - Scoped ML Kit barcode scanner `close()` to scanner lifetime rather than retry attempts in `SlabScannerDialog.kt`.
- **Firestore UserProfile Legacy Coercion & 401 Valuation Handling:**
  - Added `parseUserProfile` / `mapUserProfileFromData` coercion in `CardRepository.kt` for legacy string `dailySyncEnabled` values and auto-repaired legacy records to boolean in `ensureUserProfile`.
  - Hardened `MarketPriceService.kt` to short-circuit redundant Browse fallback calls on HTTP 401/403, isolate TCGPlayer valuation from eBay HTTP errors, and surface clear Secret-reconnection errors.
- **eBay Policies, Inventory Locations & 4-Step Setup Workflow:**
  - Added `GET /sell/inventory/v1/location` (`getInventoryLocations`) and `POST /sell/inventory/v1/location/{merchantLocationKey}` (`createInventoryLocation`) in `MarketplaceApiClients.kt` and `MarketplaceCrossListService.kt`.
  - Updated `pushToEbay` to auto-resolve the first `ENABLED` merchant location key when `EBAY_MERCHANT_LOCATION_KEY` is omitted.
  - Built `EbaySetupDialog.kt` (linked from **eBay Setup & IDs** in `PlatformsScreen.kt`) with the 4-step seller checklist, Seller Hub & eBay Developer Portal links, marketplace selector, optional ephemeral session OAuth token field (memory-only), copyable policy IDs & inventory locations, and inline **Create Inventory Location** form.

## Last Verified Status (2026-12-30)
- **Unit Tests:** `85/85` passing (`0 failed, 0 errors, 0 skipped`) via `./gradlew :app:testDebugUnitTest`.
- **Android Lint:** `0 errors`, `39 warnings` (all pinned version hints) via `./gradlew :app:lintDebug`.
- **Build:** `compile_applet` verified after final edits.
- **Firestore Emulator Tests:** `9/9` passing (last run prior to Kotlin-only follow-ups).

## Next Steps
1. Test Google Sign-In, front/back camera scanning, batch workflow, spreadsheet editing, and Back navigation on a real device/preview.
2. Add live API credentials in **AI Studio → Secrets** (`EBAY_*`, `TCGPLAYER_*`, `SHOPIFY_*`, `MERCARI_*`, `FACEBOOK_*`). Use **Store & Marketplaces → eBay Setup & IDs** after generating a fresh User OAuth token with `sell.account` and `sell.inventory` scopes to fetch/create your policy IDs and `merchantLocationKey`.
3. Confirm all composite indexes in `firestore.indexes.json` are deployed in Firebase Console.
4. Test low-risk draft/live listings on each connected marketplace and verify expired-token/retry UX.
5. Push to GitHub or export APK/AAB from the settings menu when ready.
