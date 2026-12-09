import process from "node:process";
const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_tech_01";
const BOB_UID = "bob_tech_02";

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

const past = (ms = 2000) => new Date(Date.now() - ms);

test("Unauthenticated user cannot read or write any Fibermaps collection", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection(`users/${ALICE_UID}/projects`).get());
  await assertFails(unauth.collection(`users/${ALICE_UID}/nodes`).get());
  await assertFails(unauth.collection(`users/${ALICE_UID}/cables`).get());
  await assertFails(unauth.collection(`users/${ALICE_UID}/splices`).get());
  await assertFails(unauth.collection(`users/${ALICE_UID}/tickets`).get());
  await assertFails(
    unauth.doc(`users/${ALICE_UID}/projects/proj_1`).set({
      userId: ALICE_UID,
      name: "Sector Norte",
      city: "Bogota",
      description: "",
      centerLat: 4.65,
      centerLng: -74.08,
      createdAt: past(),
      updatedAt: past(),
    })
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's data", async () => {
  const ts = past(5000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().doc(`users/${ALICE_UID}/projects/proj_1`).set({
      userId: ALICE_UID,
      name: "Red Norte",
      city: "Lima",
      description: "Backbone",
      centerLat: -12.04,
      centerLng: -77.04,
      createdAt: ts,
      updatedAt: ts,
    });
    await ctx.firestore().doc(`users/${ALICE_UID}/nodes/node_1`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      code: "CTO-01",
      name: "CTO Av Principal",
      nodeType: "CTO",
      status: "ACTIVE",
      lat: -12.04,
      lng: -77.04,
      totalPorts: 16,
      usedPorts: 8,
      splitterRatio: "1:16",
      powerDbm: -17.4,
      createdAt: ts,
      updatedAt: ts,
    });
  });

  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bob.doc(`users/${ALICE_UID}/projects/proj_1`).get());
  await assertFails(bob.collection(`users/${ALICE_UID}/projects`).get());
  await assertFails(bob.doc(`users/${ALICE_UID}/nodes/node_1`).get());
  await assertFails(
    bob.doc(`users/${ALICE_UID}/nodes/node_1`).update({ name: "Hijacked", updatedAt: past() })
  );
  await assertFails(bob.doc(`users/${ALICE_UID}/nodes/node_1`).delete());
});

test("Owner can create, update, list, and delete FiberProject; rejects ghost fields & future timestamps", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = past(5000);

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/projects/proj_1`).set({
      userId: ALICE_UID,
      name: "Zona Industrial",
      city: "Monterrey",
      description: "Despliegue GPON fase 1",
      centerLat: 25.68,
      centerLng: -100.31,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(alice.collection(`users/${ALICE_UID}/projects`).get());

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/projects/proj_1`).update({
      name: "Zona Industrial Fase 2",
      updatedAt: past(1000),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    alice.doc(`users/${ALICE_UID}/projects/proj_1`).update({
      createdAt: past(500),
      updatedAt: past(500),
    })
  );

  // Reject ghost field / @DocumentId id field
  await assertFails(
    alice.doc(`users/${ALICE_UID}/projects/proj_2`).set({
      id: "proj_2",
      userId: ALICE_UID,
      name: "Bad",
      city: "",
      description: "",
      centerLat: 0,
      centerLng: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject future timestamp
  await assertFails(
    alice.doc(`users/${ALICE_UID}/projects/proj_3`).set({
      userId: ALICE_UID,
      name: "Future",
      city: "",
      description: "",
      centerLat: 0,
      centerLng: 0,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: ts,
    })
  );

  await assertSucceeds(alice.doc(`users/${ALICE_UID}/projects/proj_1`).delete());
});

test("FiberNode create, port-occupancy guard, reposition update, and projectId filter query", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = past(5000);

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/nodes/cto_01`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      code: "CTO-01",
      name: "Caja Calle 5",
      nodeType: "CTO",
      status: "ACTIVE",
      lat: 19.4326,
      lng: -99.1332,
      totalPorts: 16,
      usedPorts: 10,
      splitterRatio: "1:16",
      powerDbm: -16.8,
      notes: "Poste concreto 9m",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Query aligned with Kotlin repository
  await assertSucceeds(
    alice.collection(`users/${ALICE_UID}/nodes`).where("projectId", "==", "proj_1").get()
  );

  // Action: Reposition node
  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/nodes/cto_01`).update({
      lat: 19.4330,
      lng: -99.1335,
      updatedAt: past(1000),
    })
  );

  // Reject usedPorts > totalPorts
  await assertFails(
    alice.doc(`users/${ALICE_UID}/nodes/cto_01`).update({
      usedPorts: 20,
      updatedAt: past(500),
    })
  );

  // Reject invalid nodeType
  await assertFails(
    alice.doc(`users/${ALICE_UID}/nodes/bad_node`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      code: "X-1",
      name: "Bad",
      nodeType: "ROUTER",
      status: "ACTIVE",
      lat: 0,
      lng: 0,
      totalPorts: 0,
      usedPorts: 0,
      splitterRatio: "NONE",
      powerDbm: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("FiberCable create & update; rejects self-loop cable (fromNodeId == toNodeId)", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = past(4000);

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/cables/cab_1`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      code: "TRK-24F-01",
      name: "Troncal Norte",
      cableType: "FEEDER",
      status: "ACTIVE",
      fromNodeId: "olt_1",
      toNodeId: "ceo_1",
      fiberCount: 24,
      lengthMeters: 420.5,
      reserveMeters: 30,
      attenuationDbPerKm: 0.35,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertFails(
    alice.doc(`users/${ALICE_UID}/cables/cab_loop`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      code: "LOOP",
      name: "Self loop",
      cableType: "DROP",
      status: "ACTIVE",
      fromNodeId: "cto_1",
      toNodeId: "cto_1",
      fiberCount: 1,
      lengthMeters: 10,
      reserveMeters: 0,
      attenuationDbPerKm: 0.35,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("FiberSplice TIA-598 create, update, and bounds check", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = past(4000);

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/splices/spl_1`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      enclosureNodeId: "ceo_1",
      inCableName: "TRK-24F-01",
      inStrand: 1,
      outCableName: "DIST-12F-02",
      outStrand: 4,
      spliceType: "FUSION",
      lossDb: 0.05,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertFails(
    alice.doc(`users/${ALICE_UID}/splices/spl_bad`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      enclosureNodeId: "ceo_1",
      inCableName: "TRK-24F-01",
      inStrand: 200,
      outCableName: "DIST-12F-02",
      outStrand: 1,
      spliceType: "FUSION",
      lossDb: 0.05,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("FieldTicket workflow and terminal RESOLVED lock", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = past(5000);

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/tickets/tk_1`).set({
      userId: ALICE_UID,
      projectId: "proj_1",
      title: "Corte en troncal Av Sur",
      category: "FIBER_CUT",
      priority: "CRITICAL",
      status: "OPEN",
      nodeCode: "CEO-02",
      description: "Alarma LOS masiva en puerto PON 3",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    alice.doc(`users/${ALICE_UID}/tickets/tk_1`).update({
      status: "RESOLVED",
      updatedAt: past(1000),
    })
  );

  // Terminal state lock: cannot update once RESOLVED
  await assertFails(
    alice.doc(`users/${ALICE_UID}/tickets/tk_1`).update({
      status: "OPEN",
      updatedAt: past(500),
    })
  );
});
