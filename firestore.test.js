const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProfilePayload(uid, offsetMs = 5000) {
  const ts = new Date(Date.now() - offsetMs);
  return {
    userId: uid,
    businessName: "Sunrise Bakery",
    defaultCurrency: "$",
    paymentNote: "Pay via bank transfer or cash.",
    defaultTaxPercent: 8.5,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validRecordPayload(uid, offsetMs = 5000) {
  const ts = new Date(Date.now() - offsetMs);
  return {
    userId: uid,
    recordType: "BILL",
    invoiceNumber: "INV-1001",
    partyName: "Maya Lin",
    partyPhone: "+15551234567",
    category: "Sales",
    currency: "$",
    status: "PENDING",
    lineItems: [
      { name: "Sourdough Loaf", qty: 2, unitPrice: 6.5 },
      { name: "Espresso", qty: 1, unitPrice: 3.5 },
    ],
    subtotal: 16.5,
    taxPercent: 10.0,
    taxAmount: 1.65,
    discountAmount: 0.0,
    totalAmount: 18.15,
    notes: "Pickup at 4 PM",
    whatsappMessage: "*Invoice INV-1001* Total: $18.15",
    aiSummary: "2x Sourdough Loaf, 1x Espresso for Maya Lin",
    issueDateText: "2026-12-10",
    sourceMethod: "MANUAL",
    createdAt: ts,
    updatedAt: ts,
  };
}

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

test("Unauthenticated users cannot read or write profiles or records", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("records").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("records")
      .doc("rec_1")
      .set(validRecordPayload(ALICE_UID))
  );
});

test("Authenticated owner can create, read, and update their profile, but cannot list /users", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID))
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Cannot list all users
  await assertFails(aliceDb.collection("users").get());

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      businessName: "Sunrise Artisan Bakery",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Rejects immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Authenticated owner can create, list, update status/details, and delete records", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const recordsCol = aliceDb.collection("users").doc(ALICE_UID).collection("records");

  // Empty collection list succeeds (no undefined existing() reference)
  await assertSucceeds(recordsCol.get());

  // Create valid record (no 'id' field)
  await assertSucceeds(recordsCol.doc("rec_1").set(validRecordPayload(ALICE_UID)));

  // List populated collection
  await assertSucceeds(recordsCol.get());

  // Status update action succeeds
  await assertSucceeds(
    recordsCol.doc("rec_1").update({
      status: "PAID",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // WhatsApp message + SENT status update succeeds
  await assertSucceeds(
    recordsCol.doc("rec_1").update({
      whatsappMessage: "Updated WhatsApp message",
      status: "SENT",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Rejects extra @DocumentId 'id' field on create
  await assertFails(
    recordsCol.doc("rec_2").set({
      ...validRecordPayload(ALICE_UID),
      id: "rec_2",
    })
  );

  // Rejects ghost field (Shadow Update Test)
  await assertFails(
    recordsCol.doc("rec_1").update({
      status: "PAID",
      isVerified: true,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Rejects tampered future timestamp
  await assertFails(
    recordsCol.doc("rec_3").set({
      ...validRecordPayload(ALICE_UID),
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Rejects invalid status enum
  await assertFails(
    recordsCol.doc("rec_1").update({
      status: "CANCELLED",
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Rejects invalid recordType
  await assertFails(
    recordsCol.doc("rec_4").set({
      ...validRecordPayload(ALICE_UID),
      recordType: "UNKNOWN",
    })
  );

  // Owner can delete
  await assertSucceeds(recordsCol.doc("rec_1").delete());
});

test("Cross-user isolation blocks reading, listing, writing, or deleting another user's data", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(BOB_UID).set(validProfilePayload(BOB_UID));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("records")
      .doc("bob_rec")
      .set(validRecordPayload(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  await assertFails(aliceDb.collection("users").doc(BOB_UID).get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("records").get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("records")
      .doc("bob_rec")
      .get()
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("records")
      .doc("bob_rec")
      .update({
        status: "PAID",
        updatedAt: new Date(Date.now() - 1000),
      })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(BOB_UID)
      .collection("records")
      .doc("bob_rec")
      .delete()
  );

  // Spoofed userId inside Alice's own path fails
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("records")
      .doc("spoof_rec")
      .set(validRecordPayload(BOB_UID))
  );
});
