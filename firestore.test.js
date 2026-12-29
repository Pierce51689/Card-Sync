const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_seller_123";
const BOB_UID = "bob_seller_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function buildValidCardPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Pikachu 60/64",
    characterOrPlayer: "Pikachu",
    cardSet: "Jungle",
    releaseYear: 1999,
    cardNumber: "60/64",
    condition: "Mint",
    category: "TCG",
    sportOrGame: "Pokemon",
    formattedDescription: "Pikachu 1999 Jungle edition in Mint condition",
    tags: ["pokemon", "jungle", "1999", "mint"],
    sku: "PKM-JNG-060",
    quantity: 1,
    costBasisCents: 1500,
    medianPriceCents: 4250,
    ebayMedianCents: 4400,
    tcgPlayerMedianCents: 4100,
    previousMedianCents: 3900,
    listedPriceCents: 4500,
    imageLocalPath: "/data/user/0/com.aistudio.cardsync.vrmqkp/files/cards/card_1.png",
    thumbnailBase64: "AAAA",
    listedPlatforms: ["SHOPIFY", "EBAY", "TCGPLAYER"],
    recentHistoryCents: [3900, 4250],
    recentHistoryDates: ["2026-11-28", "2026-11-29"],
    listingStatus: "ACTIVE",
    lastPriceSyncAt: now,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated user cannot read or write any card, profile, snapshot, or cross-listing", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("cards").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("cards").doc("card_1").set(buildValidCardPayload(ALICE_UID))
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("crossListings").get());
});

test("Authenticated owner: valid UserProfile create and update succeed; role/ghost keys rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Cards",
      shopifyDomain: "alice-cards.myshopify.com",
      dailySyncEnabled: true,
      defaultMarginPercent: 10,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      dailySyncEnabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field / shadow update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Authenticated owner: valid TradingCard create, list, partial update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const cardRef = aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("card_1");

  await assertSucceeds(cardRef.set(buildValidCardPayload(ALICE_UID)));

  // Bounded subcollection list succeeds for owner; limits > 200 are denied
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("cards").limit(60).get());
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("cards").limit(201).get());

  // Partial update mirroring Kotlin TradingCardRepository.updateCardPriceAndListings
  await assertSucceeds(
    cardRef.update({
      medianPriceCents: 4600,
      previousMedianCents: 4250,
      listedPriceCents: 4800,
      listedPlatforms: ["SHOPIFY", "EBAY", "TCGPLAYER", "MERCARI"],
      recentHistoryCents: [3900, 4250, 4600],
      recentHistoryDates: ["2026-11-27", "2026-11-28", "2026-11-29"],
      lastPriceSyncAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject @DocumentId `id` field in payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("card_2").set(
      buildValidCardPayload(ALICE_UID, { id: "card_2" })
    )
  );

  // Reject immutable createdAt modification
  await assertFails(
    cardRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp (> request.time)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("card_future").set(
      buildValidCardPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) })
    )
  );

  await assertSucceeds(cardRef.delete());
});

test("Authenticated owner: PriceSnapshot and CrossListingRecord create/read/update succeed; invalid values rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("card_1").set(buildValidCardPayload(ALICE_UID))
  );

  const snapRef = aliceDb
    .collection("users").doc(ALICE_UID)
    .collection("cards").doc("card_1")
    .collection("priceHistory").doc("2026-11-29");

  await assertSucceeds(
    snapRef.set({
      userId: ALICE_UID,
      cardId: "card_1",
      dateKey: "2026-11-29",
      medianPriceCents: 4250,
      ebayMedianCents: 4400,
      tcgPlayerMedianCents: 4100,
      ebaySalesCents: [4100, 4300, 4400, 4500, 4700],
      tcgPlayerSalesCents: [3900, 4000, 4100, 4200, 4300],
      sourceLabel: "LIVE_API",
      createdAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("list_1").set({
      userId: ALICE_UID,
      cardId: "card_1",
      cardTitle: "Pikachu 60/64",
      platform: "MERCARI",
      listedPriceCents: 4500,
      status: "EXPORTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject invalid dateKey format
  await assertFails(
    aliceDb
      .collection("users").doc(ALICE_UID)
      .collection("cards").doc("card_1")
      .collection("priceHistory").doc("bad_date")
      .set({
        userId: ALICE_UID,
        cardId: "card_1",
        dateKey: "11/29/2026",
        medianPriceCents: 4250,
        ebayMedianCents: 4400,
        tcgPlayerMedianCents: 4100,
        ebaySalesCents: [4400],
        tcgPlayerSalesCents: [4100],
        sourceLabel: "LIVE_API",
        createdAt: now,
      })
  );
});

test("Cross-user isolation: Bob cannot read, list, create, update, or delete Alice's cards or history", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(ALICE_UID).collection("cards").doc("alice_card").set(buildValidCardPayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("cards").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("cards").doc("alice_card").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("cards").doc("alice_card").update({
      title: "Hijacked Card",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("cards").doc("alice_card").delete());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("cards").doc("bob_spoof").set(buildValidCardPayload(BOB_UID))
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("sheetConfig").doc("default").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("linkedUrls").get());
});

test("Spreadsheet fields on TradingCard, sheetConfig, and linkedUrls enforce owner isolation and bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  // Valid card with formulas, custom cells, listingUrl, and long description
  const cardRef = aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("sheet_card_1");
  await assertSucceeds(
    cardRef.set(
      buildValidCardPayload(ALICE_UID, {
        formattedDescription: "A".repeat(1000),
        listingUrl: "https://www.ebay.com/itm/1234567890",
        cellFormulas: { ask: "=N2*1.15", net_profit: "=(O2-M2-Q2)*L2" },
        customCells: { col_grade: "PSA 10", col_bonus: "=O2*0.05" },
      })
    )
  );

  // Reject javascript: or file:// listingUrl and oversized cellFormulas (> 30)
  await assertFails(
    cardRef.update({
      listingUrl: "javascript:alert(1)",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  const tooManyFormulas = {};
  for (let i = 0; i < 31; i++) tooManyFormulas[`k${i}`] = `=${i}`;
  await assertFails(
    cardRef.update({
      cellFormulas: tooManyFormulas,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // sheetConfig create & partial update
  const cfgRef = aliceDb.collection("users").doc(ALICE_UID).collection("sheetConfig").doc("default");
  await assertSucceeds(
    cfgRef.set({
      userId: ALICE_UID,
      customColumns: ["col_grade|Grade|110|TEXT", "col_roi2|Net 2|100|CURRENCY"],
      namedVariables: { FEE_RATE: "0.1325", SHIPPING: "1.25" },
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    cfgRef.update({
      namedVariables: { FEE_RATE: "0.125", SHIPPING: "1.50" },
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("sheetConfig").doc("default").get());

  // linkedUrls create, update, invalid scheme rejection, and list
  const linkRef = aliceDb.collection("users").doc(ALICE_UID).collection("linkedUrls").doc("link_1");
  await assertSucceeds(
    linkRef.set({
      userId: ALICE_UID,
      label: "Main eBay Store",
      url: "https://www.ebay.com/str/cardsync",
      platformHint: "eBay",
      notes: "Primary binder stock",
      trackedQuantity: 12,
      trackedPriceCents: 4999,
      lastStatus: "UNCHECKED",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("linkedUrls").limit(100).get());
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("linkedUrls").get());
  await assertSucceeds(
    linkRef.update({
      lastStatus: "SYNCED",
      lastSummary: "HTTP 200 • Price $49.99",
      lastCheckedAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("linkedUrls").doc("link_bad").set({
      userId: ALICE_UID,
      label: "Bad URL",
      url: "file:///etc/passwd",
      platformHint: "Custom",
      trackedQuantity: 1,
      trackedPriceCents: 100,
      lastStatus: "UNCHECKED",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("linkedUrls").get());
});

test("Hardened rules block /users list, orphaned priceHistory, and immutable crossListing platform", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // Root /users collection listing must always be denied
  await assertFails(aliceDb.collection("users").get());

  // Orphaned priceHistory create (parent card does not exist) must fail
  await assertFails(
    aliceDb
      .collection("users").doc(ALICE_UID)
      .collection("cards").doc("missing_card")
      .collection("priceHistory").doc("2026-12-27")
      .set({
        userId: ALICE_UID,
        cardId: "missing_card",
        dateKey: "2026-12-27",
        medianPriceCents: 1000,
        ebayMedianCents: 1000,
        tcgPlayerMedianCents: 0,
        ebaySalesCents: [1000],
        tcgPlayerSalesCents: [],
        sourceLabel: "LIVE_API",
        createdAt: now,
      })
  );

  // Atomic WriteBatch creating card + initial priceHistory together must succeed via existsAfter()
  const batch = aliceDb.batch();
  const batchCardRef = aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("batch_card_1");
  const batchSnapRef = batchCardRef.collection("priceHistory").doc("2026-12-27");
  batch.set(batchCardRef, buildValidCardPayload(ALICE_UID));
  batch.set(batchSnapRef, {
    userId: ALICE_UID,
    cardId: "batch_card_1",
    dateKey: "2026-12-27",
    medianPriceCents: 4250,
    ebayMedianCents: 4400,
    tcgPlayerMedianCents: 4100,
    ebaySalesCents: [4400],
    tcgPlayerSalesCents: [4100],
    sourceLabel: "LIVE_API",
    createdAt: now,
  });
  await assertSucceeds(batch.commit());

  // Indexed scoped queries succeed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cards")
      .where("listingStatus", "in", ["DRAFT", "ACTIVE"])
      .orderBy("updatedAt", "desc")
      .limit(50)
      .get()
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cards")
      .where("category", "==", "TCG")
      .orderBy("updatedAt", "desc")
      .limit(50)
      .get()
  );

  // crossListings platform is immutable on update and scoped query succeeds
  const listRef = aliceDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("batch_card_1_EBAY");
  await assertSucceeds(
    listRef.set({
      userId: ALICE_UID,
      cardId: "batch_card_1",
      cardTitle: "Pikachu 60/64",
      platform: "EBAY",
      listedPriceCents: 4500,
      status: "SYNCED",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("crossListings")
      .where("cardId", "==", "batch_card_1")
      .orderBy("updatedAt", "desc")
      .limit(25)
      .get()
  );
  await assertFails(
    listRef.update({
      platform: "MERCARI",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  // Orphaned crossListing create (parent card does not exist) must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("missing_card_EBAY").set({
      userId: ALICE_UID,
      cardId: "missing_card",
      cardTitle: "Ghost Card",
      platform: "EBAY",
      listedPriceCents: 1000,
      status: "LISTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // priceHistory create with mismatched dateKey != snapshotId must fail
  await assertFails(
    aliceDb
      .collection("users").doc(ALICE_UID)
      .collection("cards").doc("batch_card_1")
      .collection("priceHistory").doc("2026-12-26")
      .set({
        userId: ALICE_UID,
        cardId: "batch_card_1",
        dateKey: "2026-12-27",
        medianPriceCents: 4250,
        ebayMedianCents: 4400,
        tcgPlayerMedianCents: 4100,
        ebaySalesCents: [4400],
        tcgPlayerSalesCents: [4100],
        sourceLabel: "LIVE_API",
        createdAt: now,
      })
  );

  // Tie-breaker ordered query matching CardRepository.observeCardsWindow succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("cards")
      .orderBy("updatedAt", "desc")
      .orderBy("__name__", "desc")
      .limit(60)
      .get()
  );

  // Server-side count() aggregation check against /cards allow list rule via emulator REST API
  const { strict: assert } = require("node:assert");
  const fakeJwt =
    Buffer.from(JSON.stringify({ alg: "none", typ: "JWT" })).toString("base64url") + "." +
    Buffer.from(JSON.stringify({
      user_id: ALICE_UID,
      sub: ALICE_UID,
      iss: `https://securetoken.google.com/${PROJECT_ID}`,
      aud: PROJECT_ID,
    })).toString("base64url") + ".";
  const aggRes = await fetch(
    `http://${emulatorHost}:${emulatorPort}/v1/projects/${PROJECT_ID}/databases/(default)/documents/users/${ALICE_UID}:runAggregationQuery`,
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${fakeJwt}`,
      },
      body: JSON.stringify({
        structuredAggregationQuery: {
          aggregations: [{ count: {}, alias: "card_count" }],
          structuredQuery: { from: [{ collectionId: "cards" }] },
        },
      }),
    }
  );
  assert.equal(aggRes.status, 200, `Expected count() aggregation 200, got ${aggRes.status}`);
  const aggBody = await aggRes.json();
  assert.equal(aggBody[0]?.result?.aggregateFields?.card_count?.integerValue, "1");
});

test("PhotoCloudAsset (/photoAssets) enforces owner isolation, provider enums, URL safety, and immutable provider", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  const assetRef = aliceDb.collection("users").doc(ALICE_UID).collection("photoAssets").doc("gp_asset_1");
  await assertSucceeds(
    assetRef.set({
      userId: ALICE_UID,
      provider: "GOOGLE_PHOTOS",
      direction: "UPLOADED",
      fileName: "pikachu_studio.png",
      cardId: "card_1",
      cardTitle: "Pikachu 60/64",
      remoteItemId: "gp_media_987",
      remoteUrl: "https://photos.google.com/lr/photo/abc123",
      albumName: "CardSync Studio",
      mimeType: "image/png",
      width: 1800,
      height: 2520,
      sizeBytes: 2450120,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Scoped provider query + card query + update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("photoAssets")
      .where("provider", "==", "GOOGLE_PHOTOS")
      .orderBy("updatedAt", "desc")
      .limit(40)
      .get()
  );
  await assertSucceeds(
    assetRef.update({
      direction: "BIDIRECTIONAL",
      cardId: "card_2",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Immutable provider cannot be swapped on update
  await assertFails(
    assetRef.update({
      provider: "ONEDRIVE_PHOTOS",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Invalid provider enum or unsafe remoteUrl scheme rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("photoAssets").doc("bad_provider").set({
      userId: ALICE_UID,
      provider: "DROPBOX",
      direction: "IMPORTED",
      fileName: "bad.jpg",
      mimeType: "image/jpeg",
      width: 100,
      height: 100,
      sizeBytes: 1024,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("photoAssets").doc("bad_url").set({
      userId: ALICE_UID,
      provider: "ICLOUD_PHOTOS",
      direction: "IMPORTED",
      fileName: "bad_url.jpg",
      remoteUrl: "javascript:alert(1)",
      mimeType: "image/jpeg",
      width: 100,
      height: 100,
      sizeBytes: 1024,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cross-user and unauthenticated access rejected
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("photoAssets").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("photoAssets").doc("gp_asset_1").delete());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("photoAssets").get());

  await assertSucceeds(assetRef.delete());
});

test("CrossListing enforces valid cardId format, deterministic tie-breaker query, and owner-only updates/deletes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  const cardRef = aliceDb.collection("users").doc(ALICE_UID).collection("cards").doc("card_cl_test");
  await assertSucceeds(
    cardRef.set({
      userId: ALICE_UID,
      title: "Pikachu 60/64 Jungle",
      characterOrPlayer: "Pikachu",
      cardSet: "Jungle",
      releaseYear: 1999,
      condition: "Near Mint",
      category: "TCG",
      sportOrGame: "Pokemon",
      formattedDescription: "Pikachu 1999 Jungle edition in Near Mint condition",
      tags: ["pokemon"],
      quantity: 1,
      medianPriceCents: 1500,
      listedPriceCents: 1800,
      listedPlatforms: ["EBAY"],
      listingStatus: "ACTIVE",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Invalid cardId containing path slash must be rejected before existsAfter lookup
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("bad_cl_slash").set({
      userId: ALICE_UID,
      cardId: "card/evil",
      cardTitle: "Bad Card",
      platform: "EBAY",
      listedPriceCents: 1000,
      status: "LISTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  const clRef = aliceDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("card_cl_test_EBAY");
  await assertSucceeds(
    clRef.set({
      userId: ALICE_UID,
      cardId: "card_cl_test",
      cardTitle: "Pikachu 60/64 Jungle",
      platform: "EBAY",
      listedPriceCents: 1800,
      status: "LISTED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Tie-breaker query matching CardRepository.observeCrossListingsForCard
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("crossListings")
      .where("cardId", "==", "card_cl_test")
      .orderBy("updatedAt", "desc")
      .orderBy("__name__", "desc")
      .limit(25)
      .get()
  );

  // Cross-user update and delete denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("card_cl_test_EBAY").update({
    listedPriceCents: 1,
    updatedAt: new Date(Date.now() - 500),
  }));
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("card_cl_test_EBAY").delete());

  // Existing document with mismatched userId cannot be updated or deleted even under matching path
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(ALICE_UID).collection("crossListings").doc("corrupted_doc").set({
      userId: BOB_UID,
      cardId: "card_cl_test",
      cardTitle: "Corrupted Owner",
      platform: "EBAY",
      listedPriceCents: 1000,
      status: "LISTED",
      createdAt: now,
      updatedAt: now,
    });
  });
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("crossListings").doc("corrupted_doc").delete()
  );

  await assertSucceeds(clRef.delete());
});


