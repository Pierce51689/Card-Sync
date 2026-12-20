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

  // Empty or populated subcollection list succeeds for owner
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("cards").get());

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
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("linkedUrls").get());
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

