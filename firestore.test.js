const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { setLogLevel } = require("firebase/firestore");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

// These tests make the rules refuse writes on purpose, and the client logs a warning for each refusal.
// assertFails checks the refusals, so only log errors.
setLogLevel("error");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";
const CHARLIE_UID = "charlie_uid_003";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastTimestamp(msAgo = 2000) {
  return new Date(Date.now() - msAgo);
}

function futureTimestamp(msAhead = 60000) {
  return new Date(Date.now() + msAhead);
}

function buildUserCreate(uid, name = "Alice", peerId = "peer_alice_hex", ts = pastTimestamp(5000)) {
  return {
    uid,
    displayName: name,
    peerId,
    avatarColorHex: 0xff1e88e5,
    createdAt: ts,
    updatedAt: ts,
  };
}

function buildUserBackup(uid, ts = pastTimestamp(2000)) {
  return {
    uid,
    schemaVersion: 1,
    payloadJson: JSON.stringify({ format: "competitive-words-backup", version: 1, rulesets: [] }),
    summaryLabel: "Alice • 4W • 2 rulesets",
    matchesPlayed: 7,
    wins: 4,
    customRulesetCount: 2,
    updatedAt: ts,
  };
}

function buildRoomCreate(hostUid, roomCode = "K7M2QP", ts = pastTimestamp(5000)) {
  return {
    roomCode,
    hostUid,
    hostName: "Alice",
    status: "WAITING",
    maxPlayers: 4,
    rulesetName: "Classic 15x15",
    boardWidth: 15,
    boardHeight: 15,
    languageCode: "en",
    matchId: "",
    memberUids: [hostUid],
    members: [
      {
        uid: hostUid,
        peerId: "peer_alice_hex",
        displayName: "Alice",
        ready: true,
      },
    ],
    createdAt: ts,
    updatedAt: ts,
  };
}

function buildSnapshot(matchId, turnNumber, activeTurnUid, activeTurnName, updatedByUid, status = "IN_PROGRESS", ts = pastTimestamp(1000)) {
  return {
    matchId,
    turnNumber,
    activeTurnUid,
    activeTurnName,
    status,
    scoresSummary: "Alice: 18 • Bob: 12",
    snapshotJson: JSON.stringify({ v: 1, matchId, turnNumber }),
    memberUids: [ALICE_UID, BOB_UID],
    updatedByUid,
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

// --- 1. UNAUTHENTICATED ACCESS DENIALS ---

test("Unauthenticated users cannot read or write users, backups, rooms, snapshots, or messages", async () => {
  // Seed real documents first so every denial below is about authentication, not missing data.
  const seededMessage = {
    senderUid: ALICE_UID,
    senderPeerId: "peer_alice_hex",
    targetPeerId: "",
    messageType: "hello",
    clientSeq: 1,
    memberUids: [ALICE_UID, BOB_UID],
    payload: { t: "hello", peerId: "peer_alice_hex", name: "Alice", checksums: { en_enable: "abc123" } },
    createdAt: pastTimestamp(1000),
  };
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(ALICE_UID).set(buildUserCreate(ALICE_UID));
    await db.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").set(buildUserBackup(ALICE_UID));
    const room = buildRoomCreate(ALICE_UID, "H3J5KM");
    room.memberUids = [ALICE_UID, BOB_UID];
    await db.collection("rooms").doc("room_1").set(room);
    await db.collection("rooms").doc("room_1").collection("snapshots").doc("latest")
      .set(buildSnapshot("match_1", 3, ALICE_UID, "Alice", ALICE_UID));
    await db.collection("rooms").doc("room_1").collection("messages").doc("msg_1").set(seededMessage);
  });

  // Control: a signed-in member can read the same seeded documents.
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(aliceDb.collection("rooms").doc("room_1").collection("snapshots").doc("latest").get());
  await assertSucceeds(aliceDb.collection("rooms").doc("room_1").collection("messages").doc("msg_1").get());

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  // Users and backups
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(BOB_UID).set(buildUserCreate(BOB_UID, "Bob", "peer_bob_hex")));
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").set(buildUserBackup(ALICE_UID)));
  // Rooms
  await assertFails(unauthDb.collection("rooms").doc("room_1").get());
  await assertFails(unauthDb.collection("rooms").where("status", "==", "WAITING").limit(20).get());
  await assertFails(unauthDb.collection("rooms").doc("room_2").set(buildRoomCreate(ALICE_UID, "P2Q4RS")));
  // Snapshots
  await assertFails(unauthDb.collection("rooms").doc("room_1").collection("snapshots").doc("latest").get());
  await assertFails(unauthDb.collection("rooms").doc("room_1").collection("snapshots").get());
  await assertFails(
    unauthDb.collection("rooms").doc("room_1").collection("snapshots").doc("latest")
      .set(buildSnapshot("match_1", 4, BOB_UID, "Bob", ALICE_UID))
  );
  // Messages
  await assertFails(unauthDb.collection("rooms").doc("room_1").collection("messages").doc("msg_1").get());
  await assertFails(unauthDb.collection("rooms").doc("room_1").collection("messages").get());
  await assertFails(
    unauthDb.collection("rooms").doc("room_1").collection("messages").doc("msg_2")
      .set({ ...seededMessage, clientSeq: 2, createdAt: pastTimestamp(500) })
  );
});

// --- 2. USER PROFILE & CLOUD BACKUP RULES (/users/{userId}, /users/{userId}/backups/{backupId}) ---

test("User profile: owner create, partial update, and cross-user isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(buildUserCreate(ALICE_UID))
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Updated",
      peerId: "peer_alice_hex",
      avatarColorHex: 0xff43a047,
      updatedAt: pastTimestamp(1000),
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: pastTimestamp(500),
      updatedAt: pastTimestamp(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      uid: BOB_UID,
      updatedAt: pastTimestamp(500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Future Alice",
      updatedAt: futureTimestamp(),
    })
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").get());
  await assertFails(aliceDb.collection("users").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: pastTimestamp(500),
    })
  );

  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      id: BOB_UID,
      ...buildUserCreate(BOB_UID, "Bob", "peer_bob_hex"),
    })
  );
});

test("User cloud backups: owner read/write/list succeeds; cross-user and tampered payloads fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const aliceBackupRef = aliceDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync");

  await assertSucceeds(aliceBackupRef.set(buildUserBackup(ALICE_UID)));
  await assertSucceeds(aliceBackupRef.get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("backups").get());

  // Update backup with newer counts
  await assertSucceeds(
    aliceBackupRef.set({
      ...buildUserBackup(ALICE_UID, pastTimestamp(500)),
      matchesPlayed: 8,
      wins: 5,
    })
  );

  // Reject future timestamp or spoofed uid or negative counts
  await assertFails(
    aliceBackupRef.set({
      ...buildUserBackup(ALICE_UID, futureTimestamp()),
    })
  );
  await assertFails(
    aliceBackupRef.set({
      ...buildUserBackup(BOB_UID),
    })
  );
  await assertFails(
    aliceBackupRef.set({
      ...buildUserBackup(ALICE_UID),
      wins: -1,
    })
  );

  // Cross-user access denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("backups").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").set(buildUserBackup(ALICE_UID))
  );
});

test("Turn alert devices: only the owner can register, list, renew and remove a phone", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();
  const devicesOf = (db, uid) => db.collection("users").doc(uid).collection("devices");
  const device = (ts = pastTimestamp()) => ({ platform: "android", updatedAt: ts });
  const PHONE = "cXhT0-abc_DEF123456789";

  await assertSucceeds(devicesOf(aliceDb, ALICE_UID).doc(PHONE).set(device()));
  await assertSucceeds(devicesOf(aliceDb, ALICE_UID).doc(PHONE).set(device(pastTimestamp(500))));
  await assertSucceeds(devicesOf(aliceDb, ALICE_UID).get());
  await assertSucceeds(devicesOf(aliceDb, ALICE_UID).where("updatedAt", "<", pastTimestamp(60000)).get());

  // An opponent must not learn which phones a player has, or add their own to hear the player's turns.
  for (const db of [bobDb, anonDb]) {
    await assertFails(devicesOf(db, ALICE_UID).get());
    await assertFails(devicesOf(db, ALICE_UID).doc(PHONE).get());
    await assertFails(devicesOf(db, ALICE_UID).doc("intruder_phone").set(device()));
    await assertFails(devicesOf(db, ALICE_UID).doc(PHONE).delete());
  }

  // Nothing but the two fields, a sane ID and a time that isn't in the future.
  const own = devicesOf(aliceDb, ALICE_UID);
  await assertFails(own.doc(PHONE).set({ ...device(), model: "Pixel" }));
  await assertFails(own.doc(PHONE).set({ platform: "android" }));
  await assertFails(own.doc(PHONE).set({ ...device(), platform: "ios" }));
  await assertFails(own.doc(PHONE).set(device(futureTimestamp())));
  await assertFails(own.doc("has space").set(device()));
  await assertFails(own.doc("a".repeat(129)).set(device()));

  await assertSucceeds(own.doc(PHONE).delete());
});

// --- 3. MULTIPLAYER ROOM LIFECYCLE + ASYNC TURN PROGRESS + ONE-TAP CLOUD REMATCH ---

test("Room lifecycle: create, join, start, async turn updates, finish, rematch, and invalid transitions", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  const roomRefAlice = aliceDb.collection("rooms").doc("room_001");
  const roomRefBob = bobDb.collection("rooms").doc("room_001");
  const roomRefCharlie = charlieDb.collection("rooms").doc("room_001");

  await assertSucceeds(roomRefAlice.set(buildRoomCreate(ALICE_UID, "K7M2QP")));

  await assertFails(
    aliceDb.collection("rooms").doc("room_bad").set(buildRoomCreate(ALICE_UID, "bad!"))
  );

  await assertSucceeds(
    aliceDb.collection("rooms").where("memberUids", "array-contains", ALICE_UID).limit(20).get()
  );
  await assertSucceeds(
    bobDb.collection("rooms").where("status", "==", "WAITING").limit(20).get()
  );
  await assertSucceeds(
    bobDb
      .collection("rooms")
      .where("roomCode", "==", "K7M2QP")
      .where("status", "==", "WAITING")
      .limit(1)
      .get()
  );
  await assertFails(bobDb.collection("rooms").get());
  await assertFails(bobDb.collection("rooms").where("status", "==", "WAITING").limit(50).get());

  // Host cannot start match with only 1 player
  await assertFails(
    roomRefAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_001",
      updatedAt: pastTimestamp(1000),
    })
  );

  const bobMember = {
    uid: BOB_UID,
    peerId: "peer_bob_hex",
    displayName: "Bob",
    ready: true,
  };
  const aliceMember = {
    uid: ALICE_UID,
    peerId: "peer_alice_hex",
    displayName: "Alice",
    ready: true,
  };
  await assertSucceeds(
    roomRefBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(1000),
    })
  );

  await assertFails(
    roomRefBob.update({
      status: "IN_PROGRESS",
      matchId: "match_hijack",
      updatedAt: pastTimestamp(500),
    })
  );
  await assertFails(
    roomRefBob.update({
      hostUid: BOB_UID,
      updatedAt: pastTimestamp(500),
    })
  );

  await assertSucceeds(
    roomRefBob.update({
      memberUids: [ALICE_UID],
      members: [aliceMember],
      updatedAt: pastTimestamp(900),
    })
  );
  await assertSucceeds(
    roomRefBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(800),
    })
  );

  // Host starts the online match (WAITING -> IN_PROGRESS) with async turn metadata
  await assertSucceeds(
    roomRefAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_001",
      rulesetName: "Classic 15x15",
      boardWidth: 15,
      boardHeight: 15,
      languageCode: "en",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      updatedAt: pastTimestamp(700),
    })
  );

  // Member updates async turn progress while IN_PROGRESS
  await assertSucceeds(
    roomRefAlice.update({
      status: "IN_PROGRESS",
      activeTurnUid: BOB_UID,
      activeTurnName: "Bob",
      turnNumber: 1,
      scoresSummary: "Alice: 24 • Bob: 0",
      updatedAt: pastTimestamp(650),
    })
  );

  // Outsider Charlie cannot read or join an IN_PROGRESS room
  await assertFails(roomRefCharlie.get());
  await assertFails(
    roomRefCharlie.update({
      memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID],
      members: [
        aliceMember,
        bobMember,
        { uid: CHARLIE_UID, peerId: "peer_c", displayName: "Charlie", ready: true },
      ],
      updatedAt: pastTimestamp(600),
    })
  );

  // Host cannot delete an IN_PROGRESS room
  await assertFails(roomRefAlice.delete());

  // Joined member Bob marks match FINISHED
  await assertSucceeds(
    roomRefBob.update({
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      turnNumber: 22,
      scoresSummary: "Alice: 210 • Bob: 224",
      updatedAt: pastTimestamp(500),
    })
  );

  // Invalid transitions from FINISHED still rejected (e.g. FINISHED -> WAITING or reusing same matchId)
  await assertFails(
    roomRefAlice.update({
      status: "WAITING",
      updatedAt: pastTimestamp(450),
    })
  );
  await assertFails(
    roomRefBob.update({
      status: "IN_PROGRESS",
      matchId: "match_001",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      rematchCount: 1,
      updatedAt: pastTimestamp(420),
    })
  );

  // Outsider cannot trigger rematch
  await assertFails(
    roomRefCharlie.update({
      status: "IN_PROGRESS",
      matchId: "match_002",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      rematchCount: 1,
      updatedAt: pastTimestamp(410),
    })
  );

  // Valid One-Tap Cloud Rematch by joined member Bob (FINISHED -> IN_PROGRESS with new matchId)
  await assertSucceeds(
    roomRefBob.update({
      status: "IN_PROGRESS",
      matchId: "match_002",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      rematchCount: 1,
      updatedAt: pastTimestamp(400),
    })
  );
});

test("Room delete: host can delete WAITING room; guest cannot", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(aliceDb.collection("rooms").doc("room_del").set(buildRoomCreate(ALICE_UID, "M9P4QR")));
  await assertFails(bobDb.collection("rooms").doc("room_del").delete());
  await assertSucceeds(aliceDb.collection("rooms").doc("room_del").delete());
});

// --- 4. ASYNC MATCH SNAPSHOTS (/rooms/{roomId}/snapshots/{snapshotId}) ---

test("Async match snapshots: members save/advance/rematch snapshots; rollback and outsiders denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  const aliceMember = { uid: ALICE_UID, peerId: "peer_alice_hex", displayName: "Alice", ready: true };
  const bobMember = { uid: BOB_UID, peerId: "peer_bob_hex", displayName: "Bob", ready: true };
  const roomAlice = aliceDb.collection("rooms").doc("room_snap");
  const roomBob = bobDb.collection("rooms").doc("room_snap");

  await assertSucceeds(roomAlice.set(buildRoomCreate(ALICE_UID, "S4N9PK")));
  await assertSucceeds(
    roomBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(3000),
    })
  );

  // Cannot create snapshot while room is still WAITING
  await assertFails(
    roomAlice.collection("snapshots").doc("latest").set(
      buildSnapshot("match_s1", 0, ALICE_UID, "Alice", ALICE_UID)
    )
  );

  // Start room match
  await assertSucceeds(
    roomAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_s1",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      updatedAt: pastTimestamp(2500),
    })
  );

  // Alice creates turn 0 snapshot
  await assertSucceeds(
    roomAlice.collection("snapshots").doc("latest").set(
      buildSnapshot("match_s1", 0, ALICE_UID, "Alice", ALICE_UID, "IN_PROGRESS", pastTimestamp(2000))
    )
  );

  // Bob reads snapshot and advances to turn 1
  await assertSucceeds(roomBob.collection("snapshots").doc("latest").get());
  await assertSucceeds(
    roomBob.collection("snapshots").doc("latest").set(
      buildSnapshot("match_s1", 1, ALICE_UID, "Alice", BOB_UID, "IN_PROGRESS", pastTimestamp(1500))
    )
  );

  // Stale rollback to turn 0 for same matchId rejected
  await assertFails(
    roomAlice.collection("snapshots").doc("latest").set(
      buildSnapshot("match_s1", 0, ALICE_UID, "Alice", ALICE_UID, "IN_PROGRESS", pastTimestamp(1000))
    )
  );

  // A delayed save for a different match than the room's current one is rejected
  await assertFails(
    roomBob.collection("snapshots").doc("latest").set(
      buildSnapshot("match_old", 2, ALICE_UID, "Alice", BOB_UID, "IN_PROGRESS", pastTimestamp(1200))
    )
  );

  // Spoofed updatedByUid rejected
  await assertFails(
    roomBob.collection("snapshots").doc("latest").set(
      buildSnapshot("match_s1", 2, ALICE_UID, "Alice", ALICE_UID, "IN_PROGRESS", pastTimestamp(900))
    )
  );

  // Outsider Charlie denied read and write
  await assertFails(
    charlieDb.collection("rooms").doc("room_snap").collection("snapshots").doc("latest").get()
  );
  await assertFails(
    charlieDb.collection("rooms").doc("room_snap").collection("snapshots").doc("latest").set(
      buildSnapshot("match_s1", 2, ALICE_UID, "Alice", CHARLIE_UID, "IN_PROGRESS", pastTimestamp(900))
    )
  );

  // Delete denied
  await assertFails(roomAlice.collection("snapshots").doc("latest").delete());

  // Finish and rematch: snapshot reset to turn 0 for new room.matchId succeeds!
  await assertSucceeds(roomBob.update({ status: "FINISHED", updatedAt: pastTimestamp(800) }));
  await assertSucceeds(
    roomBob.update({
      status: "IN_PROGRESS",
      matchId: "match_s2",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      rematchCount: 1,
      updatedAt: pastTimestamp(700),
    })
  );
  await assertSucceeds(
    roomBob.collection("snapshots").doc("latest").set(
      buildSnapshot("match_s2", 0, ALICE_UID, "Alice", BOB_UID, "IN_PROGRESS", pastTimestamp(600))
    )
  );

  // Batched rematch: the room's new matchId and the turn-zero snapshot commit together.
  await assertSucceeds(roomBob.update({ status: "FINISHED", updatedAt: pastTimestamp(500) }));
  const rematchBatch = bobDb.batch();
  rematchBatch.update(roomBob, {
    status: "IN_PROGRESS",
    matchId: "match_s3",
    activeTurnUid: ALICE_UID,
    activeTurnName: "Alice",
    turnNumber: 0,
    scoresSummary: "Alice: 0 • Bob: 0",
    rematchCount: 2,
    updatedAt: pastTimestamp(400),
  });
  rematchBatch.set(
    roomBob.collection("snapshots").doc("latest"),
    buildSnapshot("match_s3", 0, ALICE_UID, "Alice", BOB_UID, "IN_PROGRESS", pastTimestamp(400))
  );
  await assertSucceeds(rematchBatch.commit());

  // A snapshot for a match ID the room doesn't point at is still refused.
  await assertFails(
    roomBob.collection("snapshots").doc("latest").set(
      buildSnapshot("match_other", 0, ALICE_UID, "Alice", BOB_UID, "IN_PROGRESS", pastTimestamp(300))
    )
  );
});

// --- 5. REAL-TIME PROTOCOL MESSAGES (/rooms/{roomId}/messages/{messageId}) ---

test("Room messages: members relay native-Map payloads, outsiders blocked, immutable log", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  const aliceMember = { uid: ALICE_UID, peerId: "peer_alice_hex", displayName: "Alice", ready: true };
  const bobMember = { uid: BOB_UID, peerId: "peer_bob_hex", displayName: "Bob", ready: true };
  await assertSucceeds(aliceDb.collection("rooms").doc("room_msg").set(buildRoomCreate(ALICE_UID, "N4R8TV")));
  await assertSucceeds(
    bobDb.collection("rooms").doc("room_msg").update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(2000),
    })
  );

  const validMsg = {
    senderUid: ALICE_UID,
    senderPeerId: "peer_alice_hex",
    targetPeerId: "",
    messageType: "hello",
    clientSeq: 1,
    memberUids: [ALICE_UID, BOB_UID],
    payload: {
      t: "hello",
      peerId: "peer_alice_hex",
      name: "Alice",
      checksums: { en_enable: "abc123" },
    },
    createdAt: pastTimestamp(1000),
  };

  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_1").set(validMsg)
  );

  // Reliable-transport envelope and ACK frames, as the cloud lobby sends them
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_rel").set({
      ...validMsg,
      messageType: "rel",
      clientSeq: 2,
      payload: { t: "rel", seq: 1, crc: "1a2b3c4d", p: "eyJ0IjoiaGVsbG8ifQ" },
    })
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_ack").set({
      ...validMsg,
      messageType: "ack",
      clientSeq: 3,
      payload: { t: "ack", seq: 1, ok: true },
    })
  );
  // An envelope with extra fields is still refused
  await assertFails(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_rel_bad").set({
      ...validMsg,
      messageType: "rel",
      clientSeq: 4,
      payload: { t: "rel", seq: 2, crc: "00", p: "x", extra: "y" },
    })
  );
  // Envelopes and ACKs carry the sender's sequence-space id ('ss')
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_rel_ss").set({
      ...validMsg,
      messageType: "rel",
      clientSeq: 5,
      payload: { t: "rel", seq: 2, crc: "1a2b3c4d", p: "eyJ0IjoiaGVsbG8ifQ", ss: "1765000000000.0f6c2d1e" },
    })
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_ack_ss").set({
      ...validMsg,
      messageType: "ack",
      clientSeq: 6,
      payload: { t: "ack", seq: 2, ok: true, ss: "1765000000000.0f6c2d1e" },
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_ack_bad").set({
      ...validMsg,
      messageType: "ack",
      clientSeq: 7,
      payload: { t: "ack", seq: 3, ok: true, ss: "1765000000000.0f6c2d1e", extra: "y" },
    })
  );

  await assertSucceeds(
    bobDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .where("memberUids", "array-contains", BOB_UID)
      .get()
  );

  await assertFails(
    bobDb.collection("rooms").doc("room_msg").collection("messages").get()
  );

  await assertFails(
    bobDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .doc("msg_spoof")
      .set({ ...validMsg, senderUid: ALICE_UID })
  );

  await assertFails(
    aliceDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .doc("msg_bad_members")
      .set({ ...validMsg, memberUids: [ALICE_UID] })
  );

  await assertFails(
    charlieDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .doc("msg_charlie")
      .set({ ...validMsg, senderUid: CHARLIE_UID })
  );
  await assertFails(
    charlieDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .doc("msg_1")
      .get()
  );
  await assertFails(
    charlieDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );

  await assertFails(
    aliceDb
      .collection("rooms")
      .doc("room_msg")
      .collection("messages")
      .doc("msg_1")
      .update({ clientSeq: 2 })
  );
  // In a WAITING room only the sender (still a member) may delete a message, e.g. during
  // account-deletion cleanup before leaving; other members and outsiders may not.
  await assertFails(
    bobDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_1").delete()
  );
  await assertFails(
    charlieDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_1").delete()
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_1").delete()
  );
  // A guest can clean up their own lobby messages too, but not the host's.
  await assertSucceeds(
    bobDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_bob").set({
      ...validMsg,
      senderUid: BOB_UID,
      senderPeerId: "peer_bob_hex",
      clientSeq: 9,
    })
  );
  await assertFails(
    bobDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_rel").delete()
  );
  await assertSucceeds(
    bobDb.collection("rooms").doc("room_msg").collection("messages").doc("msg_bob").delete()
  );
});

test("Room quick sportsmanship reactions: allowlisted presets succeed in active and FINISHED rooms; invalid/outsider denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  const aliceMember = { uid: ALICE_UID, peerId: "peer_alice_hex", displayName: "Alice", ready: true };
  const bobMember = { uid: BOB_UID, peerId: "peer_bob_hex", displayName: "Bob", ready: true };
  const roomAlice = aliceDb.collection("rooms").doc("room_react");
  const roomBob = bobDb.collection("rooms").doc("room_react");

  await assertSucceeds(roomAlice.set(buildRoomCreate(ALICE_UID, "R3C7PQ")));
  await assertSucceeds(
    roomBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(3000),
    })
  );
  await assertSucceeds(
    roomAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_r1",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      updatedAt: pastTimestamp(2500),
    })
  );

  const validReaction = {
    senderUid: ALICE_UID,
    senderPeerId: "peer_alice_hex",
    targetPeerId: "",
    messageType: "reaction",
    clientSeq: 1001,
    memberUids: [ALICE_UID, BOB_UID],
    payload: {
      reactionId: "NICE_PLAY",
      senderName: "Alice",
    },
    createdAt: pastTimestamp(1500),
  };

  // Allowed while IN_PROGRESS
  await assertSucceeds(roomAlice.collection("messages").doc("react_1").set(validReaction));

  // Unlisted / free-text reaction payload denied
  await assertFails(
    roomAlice.collection("messages").doc("react_bad").set({
      ...validReaction,
      payload: { reactionId: "FREE_TEXT_SPAM", senderName: "Alice" },
    })
  );
  await assertFails(
    roomAlice.collection("messages").doc("react_extra").set({
      ...validReaction,
      payload: { reactionId: "NICE_PLAY", senderName: "Alice", text: "custom" },
    })
  );

  // Mark room FINISHED
  await assertSucceeds(
    roomBob.update({
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      turnNumber: 12,
      scoresSummary: "Alice: 180 • Bob: 195",
      updatedAt: pastTimestamp(1200),
    })
  );

  // Post-game sportsmanship reaction ("GOOD_GAME") succeeds even when FINISHED
  await assertSucceeds(
    roomBob.collection("messages").doc("react_gg").set({
      ...validReaction,
      senderUid: BOB_UID,
      senderPeerId: "peer_bob_hex",
      payload: { reactionId: "GOOD_GAME", senderName: "Bob" },
      createdAt: pastTimestamp(900),
    })
  );

  // Regular protocol message still blocked once FINISHED
  await assertFails(
    roomAlice.collection("messages").doc("turn_after_end").set({
      ...validReaction,
      messageType: "turn",
      payload: { t: "turn" },
    })
  );

  // Outsider Charlie denied
  await assertFails(
    charlieDb.collection("rooms").doc("room_react").collection("messages").doc("react_c").set({
      ...validReaction,
      senderUid: CHARLIE_UID,
      payload: { reactionId: "GOOD_GAME", senderName: "Charlie" },
    })
  );
});

// --- 6. ACCOUNT DELETION CLEANUP (PROFILE, BACKUP, HOSTED ROOMS, NON-HOST DEPARTURE) ---

test("Account deletion: host cleans up profile, backup, FINISHED room snapshots/messages, and room; non-host blocked", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  const aliceMember = { uid: ALICE_UID, peerId: "peer_alice_hex", displayName: "Alice", ready: true };
  const bobMember = { uid: BOB_UID, peerId: "peer_bob_hex", displayName: "Bob", ready: true };

  // Seed Alice's profile, backup, and an IN_PROGRESS room with snapshot + message
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(buildUserCreate(ALICE_UID)));
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").set(buildUserBackup(ALICE_UID))
  );
  const roomAlice = aliceDb.collection("rooms").doc("room_acc_del");
  const roomBob = bobDb.collection("rooms").doc("room_acc_del");
  await assertSucceeds(roomAlice.set(buildRoomCreate(ALICE_UID, "D3L4T9")));
  await assertSucceeds(
    roomBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(3000),
    })
  );
  await assertSucceeds(
    roomAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_del_1",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      updatedAt: pastTimestamp(2500),
    })
  );
  await assertSucceeds(
    roomAlice.collection("snapshots").doc("latest").set(
      buildSnapshot("match_del_1", 0, ALICE_UID, "Alice", ALICE_UID, "IN_PROGRESS", pastTimestamp(2000))
    )
  );
  await assertSucceeds(
    roomAlice.collection("messages").doc("m_alice").set({
      senderUid: ALICE_UID,
      senderPeerId: "peer_alice_hex",
      targetPeerId: "",
      messageType: "hello",
      clientSeq: 1,
      memberUids: [ALICE_UID, BOB_UID],
      payload: { t: "hello" },
      createdAt: pastTimestamp(1800),
    })
  );

  // While IN_PROGRESS, neither host nor guest can delete snapshots, messages, or room
  await assertFails(roomAlice.collection("snapshots").doc("latest").delete());
  await assertFails(roomAlice.collection("messages").doc("m_alice").delete());
  await assertFails(roomAlice.delete());

  // Cross-user cannot delete Alice's profile or backup
  await assertFails(bobDb.collection("users").doc(ALICE_UID).delete());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").delete());

  // A member cannot close the room; only the host can.
  await assertFails(
    roomBob.update({
      closing: true,
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      updatedAt: pastTimestamp(1300),
    })
  );

  // Host closes the room (FINISHED + closing), then cleans up snapshots, messages, and room
  await assertSucceeds(
    roomAlice.update({
      closing: true,
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      updatedAt: pastTimestamp(1200),
    })
  );

  // Once closing, members can't add children or restart the room, and nobody can reopen it.
  await assertFails(
    roomBob.collection("messages").doc("m_bob_late").set({
      senderUid: BOB_UID,
      senderPeerId: "peer_bob_hex",
      targetPeerId: "",
      messageType: "reaction",
      clientSeq: 2001,
      memberUids: [ALICE_UID, BOB_UID],
      payload: { reactionId: "NICE_PLAY", senderName: "Bob" },
      createdAt: pastTimestamp(1100),
    })
  );
  await assertFails(
    roomBob.collection("snapshots").doc("latest").set(
      buildSnapshot("match_del_1", 1, BOB_UID, "Bob", BOB_UID, "IN_PROGRESS", pastTimestamp(1100))
    )
  );
  await assertFails(
    roomBob.update({
      status: "IN_PROGRESS",
      matchId: "match_del_2",
      activeTurnUid: BOB_UID,
      activeTurnName: "Bob",
      turnNumber: 0,
      scoresSummary: "Alice: 0 • Bob: 0",
      updatedAt: pastTimestamp(1000),
    })
  );
  await assertFails(roomAlice.update({ closing: false, updatedAt: pastTimestamp(1000) }));

  // Non-host Bob & outsider Charlie still cannot delete host's snapshot, Alice's message, or room
  await assertFails(roomBob.collection("snapshots").doc("latest").delete());
  await assertFails(roomBob.collection("messages").doc("m_alice").delete());
  await assertFails(roomBob.delete());
  await assertFails(charlieDb.collection("rooms").doc("room_acc_del").delete());

  // Host Alice deletes snapshot, message, room, backup, and user profile
  await assertSucceeds(roomAlice.collection("snapshots").doc("latest").delete());
  await assertSucceeds(roomAlice.collection("messages").doc("m_alice").delete());
  await assertSucceeds(roomAlice.delete());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("backups").doc("profile_sync").delete());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Account deletion: non-host member deletes own FINISHED messages and removes self from room; cannot remove host", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const aliceMember = { uid: ALICE_UID, peerId: "peer_alice_hex", displayName: "Alice", ready: true };
  const bobMember = { uid: BOB_UID, peerId: "peer_bob_hex", displayName: "Bob", ready: true };
  const roomAlice = aliceDb.collection("rooms").doc("room_guest_del");
  const roomBob = bobDb.collection("rooms").doc("room_guest_del");

  await assertSucceeds(roomAlice.set(buildRoomCreate(ALICE_UID, "G5S7TN")));
  await assertSucceeds(
    roomBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(3000),
    })
  );
  await assertSucceeds(
    roomAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_g1",
      activeTurnUid: BOB_UID,
      activeTurnName: "Bob",
      turnNumber: 1,
      scoresSummary: "Alice: 14 • Bob: 0",
      updatedAt: pastTimestamp(2500),
    })
  );
  await assertSucceeds(
    roomBob.collection("messages").doc("m_bob").set({
      senderUid: BOB_UID,
      senderPeerId: "peer_bob_hex",
      targetPeerId: "",
      messageType: "reaction",
      clientSeq: 2,
      memberUids: [ALICE_UID, BOB_UID],
      payload: { reactionId: "NICE_PLAY", senderName: "Bob" },
      createdAt: pastTimestamp(2000),
    })
  );
  await assertSucceeds(
    roomAlice.collection("messages").doc("m_alice").set({
      senderUid: ALICE_UID,
      senderPeerId: "peer_alice_hex",
      targetPeerId: "",
      messageType: "reaction",
      clientSeq: 3,
      memberUids: [ALICE_UID, BOB_UID],
      payload: { reactionId: "NICE_PLAY", senderName: "Alice" },
      createdAt: pastTimestamp(1900),
    })
  );
  await assertSucceeds(roomBob.collection("messages").doc("m_alice").get());

  // Bob cannot remove Alice instead of himself
  await assertFails(
    roomBob.update({
      memberUids: [BOB_UID],
      members: [bobMember],
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      updatedAt: pastTimestamp(1500),
    })
  );

  // Bob marks room FINISHED, deletes his own message, then removes himself from memberUids/members
  await assertSucceeds(
    roomBob.update({
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      updatedAt: pastTimestamp(1400),
    })
  );
  await assertSucceeds(roomBob.collection("messages").doc("m_bob").delete());
  await assertSucceeds(
    roomBob.update({
      memberUids: [ALICE_UID],
      members: [aliceMember],
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      updatedAt: pastTimestamp(1000),
    })
  );

  // Leaving revokes reads of earlier messages that still list Bob; Alice keeps hers.
  await assertFails(roomBob.collection("messages").doc("m_alice").get());
  await assertFails(roomBob.collection("messages").where("memberUids", "array-contains", BOB_UID).get());
  await assertSucceeds(roomAlice.collection("messages").doc("m_alice").get());
});

test("Room board dimension bounds: 4x4 and 100x100 succeed; <4 and >100 rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_min_board").set({
      ...buildRoomCreate(ALICE_UID, "M1N4B4"),
      boardWidth: 4,
      boardHeight: 4,
    })
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc("room_max_board").set({
      ...buildRoomCreate(ALICE_UID, "M4X100"),
      boardWidth: 100,
      boardHeight: 100,
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc("room_too_small").set({
      ...buildRoomCreate(ALICE_UID, "S3M4LL"),
      boardWidth: 3,
      boardHeight: 4,
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc("room_too_large").set({
      ...buildRoomCreate(ALICE_UID, "B1G101"),
      boardWidth: 101,
      boardHeight: 15,
    })
  );
});

test("Room leave rejects memberUids/members desync evicting host and IN_PROGRESS rejects turnNumber rollback", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const aliceMember = { uid: ALICE_UID, peerId: "peer_alice_hex", displayName: "Alice", ready: true };
  const bobMember = { uid: BOB_UID, peerId: "peer_bob_hex", displayName: "Bob", ready: true };
  const roomAlice = aliceDb.collection("rooms").doc("room_desync_guard");
  const roomBob = bobDb.collection("rooms").doc("room_desync_guard");

  await assertSucceeds(roomAlice.set(buildRoomCreate(ALICE_UID, "D3S7NC")));
  await assertSucceeds(
    roomBob.update({
      memberUids: [ALICE_UID, BOB_UID],
      members: [aliceMember, bobMember],
      updatedAt: pastTimestamp(3000),
    })
  );

  // Action 2 attack: Bob removes himself from memberUids, but tries to evict Alice from members
  await assertFails(
    roomBob.update({
      memberUids: [ALICE_UID],
      members: [bobMember],
      updatedAt: pastTimestamp(2500),
    })
  );

  // Start the match at turn 3
  await assertSucceeds(
    roomAlice.update({
      status: "IN_PROGRESS",
      matchId: "match_mono_1",
      activeTurnUid: BOB_UID,
      activeTurnName: "Bob",
      turnNumber: 3,
      scoresSummary: "Alice: 22 • Bob: 14",
      updatedAt: pastTimestamp(2000),
    })
  );

  // Action 4 attack: Bob attempts to roll back room turnNumber from 3 to 1
  await assertFails(
    roomBob.update({
      status: "IN_PROGRESS",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 1,
      scoresSummary: "Alice: 0 • Bob: 0",
      updatedAt: pastTimestamp(1800),
    })
  );

  // Monotonic turn advancement (3 -> 4) succeeds
  await assertSucceeds(
    roomBob.update({
      status: "IN_PROGRESS",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 4,
      scoresSummary: "Alice: 22 • Bob: 29",
      updatedAt: pastTimestamp(1600),
    })
  );

  // One write cannot pin the counter far beyond normal play (step bound is 50,000)
  await assertFails(
    roomBob.update({
      status: "IN_PROGRESS",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 4 + 50001,
      scoresSummary: "Alice: 22 • Bob: 29",
      updatedAt: pastTimestamp(1590),
    })
  );

  // A progress write fenced on an old matchId is rejected (it would change matchId)
  await assertFails(
    roomBob.update({
      matchId: "match_stale_previous",
      status: "IN_PROGRESS",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 5,
      scoresSummary: "Alice: 22 • Bob: 29",
      updatedAt: pastTimestamp(1580),
    })
  );

  // The same write fenced on the current matchId succeeds
  await assertSucceeds(
    roomBob.update({
      matchId: "match_mono_1",
      status: "IN_PROGRESS",
      activeTurnUid: ALICE_UID,
      activeTurnName: "Alice",
      turnNumber: 5,
      scoresSummary: "Alice: 22 • Bob: 29",
      updatedAt: pastTimestamp(1570),
    })
  );

  // Action 6 attack: Bob removes himself from memberUids, but tries to evict Alice from members
  await assertFails(
    roomBob.update({
      memberUids: [ALICE_UID],
      members: [bobMember],
      status: "FINISHED",
      activeTurnUid: "",
      activeTurnName: "",
      updatedAt: pastTimestamp(1400),
    })
  );
});



