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

function validConversation(uid, now) {
  return {
    userId: uid,
    title: "Quarterly report summary",
    lastMessagePreview: "Here are the key takeaways...",
    messageCount: 1,
    createdAt: now,
    updatedAt: now,
  };
}

function validMessage(uid, conversationId, now, overrides = {}) {
  return {
    userId: uid,
    conversationId,
    role: "USER",
    text: "Summarize this PDF for me.",
    attachmentNames: ["report.pdf"],
    attachmentTypes: ["DOCUMENT"],
    attachmentSizesBytes: [42100],
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated users cannot read or write conversations or messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set(validConversation(ALICE_UID, past))
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .collection("messages")
      .doc("msg_1")
      .set(validMessage(ALICE_UID, "conv_1", past))
  );
});

test("Owner can list empty subcollection, create, partially update, and delete conversation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_1");

  // Empty list query matches repository observeConversations()
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .orderBy("updatedAt", "desc")
      .get()
  );

  await assertSucceeds(convRef.set(validConversation(ALICE_UID, created)));

  await assertSucceeds(
    convRef.update({
      title: "Updated title",
      lastMessagePreview: "Updated preview",
      messageCount: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_ghost")
      .set({ ...validConversation(ALICE_UID, created), isAdmin: true })
  );

  // Reject @DocumentId id field
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_id")
      .set({ ...validConversation(ALICE_UID, created), id: "conv_id" })
  );

  // Reject immutable createdAt change
  await assertFails(
    convRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_future")
      .set(validConversation(ALICE_UID, new Date(Date.now() + 60000)))
  );

  await assertSucceeds(convRef.delete());
});

test("Owner can batch-create conversation and message, update message text, and list messages", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_batch");
  const msgRef = convRef.collection("messages").doc("msg_1");

  const batch = aliceDb.batch();
  batch.set(convRef, validConversation(ALICE_UID, created));
  batch.set(msgRef, validMessage(ALICE_UID, "conv_batch", created));
  await assertSucceeds(batch.commit());

  await assertSucceeds(
    convRef.collection("messages").orderBy("createdAt", "asc").get()
  );

  // Attachment-only message allowed
  await assertSucceeds(
    convRef.collection("messages").doc("msg_img").set(
      validMessage(ALICE_UID, "conv_batch", created, {
        text: "",
        attachmentNames: ["photo.jpg"],
        attachmentTypes: ["IMAGE"],
        attachmentSizesBytes: [84000],
      })
    )
  );

  // Empty text + no attachments rejected
  await assertFails(
    convRef.collection("messages").doc("msg_empty").set(
      validMessage(ALICE_UID, "conv_batch", created, {
        text: "",
        attachmentNames: [],
        attachmentTypes: [],
        attachmentSizesBytes: [],
      })
    )
  );

  // Invalid role rejected
  await assertFails(
    convRef.collection("messages").doc("msg_bad_role").set(
      validMessage(ALICE_UID, "conv_batch", created, { role: "SYSTEM" })
    )
  );

  // Update text only allowed
  await assertSucceeds(
    msgRef.update({
      text: "Updated prompt text",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Changing role rejected
  await assertFails(
    msgRef.update({
      role: "MODEL",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Optional reply timing fields on MODEL message allowed
  await assertSucceeds(
    convRef.collection("messages").doc("msg_timed").set(
      validMessage(ALICE_UID, "conv_batch", created, {
        role: "MODEL",
        text: "Here is your summary.",
        attachmentNames: [],
        attachmentTypes: [],
        attachmentSizesBytes: [],
        requestSentMs: 18,
        firstWordsMs: 1240,
        totalMs: 3820,
        retriedFallback: false,
        modelUsed: "gemini-4-hydrogen",
      })
    )
  );

  // Out-of-range timing rejected
  await assertFails(
    convRef.collection("messages").doc("msg_bad_timing").set(
      validMessage(ALICE_UID, "conv_batch", created, {
        role: "MODEL",
        requestSentMs: -1,
      })
    )
  );

  // Orphaned message without parent conversation rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("missing_conv")
      .collection("messages")
      .doc("msg_orphan")
      .set(validMessage(ALICE_UID, "missing_conv", created))
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's data", async () => {
  const past = new Date(Date.now() - 5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const convRef = db
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("alice_conv");
    await convRef.set(validConversation(ALICE_UID, past));
    await convRef.collection("messages").doc("alice_msg").set(validMessage(ALICE_UID, "alice_conv", past));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceConvRef = bobDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("alice_conv");

  await assertFails(aliceConvRef.get());
  await assertFails(aliceConvRef.update({ title: "Hijacked", updatedAt: new Date(Date.now() - 1000) }));
  await assertFails(aliceConvRef.delete());
  await assertFails(aliceConvRef.collection("messages").get());
  await assertFails(aliceConvRef.collection("messages").doc("alice_msg").get());
});
