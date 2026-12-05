const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_primary_uid";
const ADMIN_EMAIL = "x.cahtpapos@gmail.com";
const ALICE_UID = "alice_warga_123";
const BOB_UID = "bob_warga_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(offsetMs = 5000) {
  return new Date(Date.now() - offsetMs);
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

test("Unauthenticated users: denied on all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("user_directory").where("visibility", "==", "PUBLIC").get());
  await assertFails(unauthDb.collection("citizens").where("userId", "==", ALICE_UID).get());
  await assertFails(unauthDb.collection("letters").where("userId", "==", ALICE_UID).get());
  await assertFails(unauthDb.collection("complaints").where("visibility", "==", "PUBLIC").get());
  await assertFails(unauthDb.collection("news").where("visibility", "==", "PUBLIC").get());
  await assertFails(unauthDb.collection("chat_messages").where("participants", "array-contains", ALICE_UID).get());
});

test("Users & RBAC: prevents role escalation, spoofed admin email, and primary admin tampering", async () => {
  const now = pastDate();

  // Regular user cannot self-assign ADMIN role
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
  }).firestore();

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice",
      fullName: "Alice",
      phone: "08123456789",
      address: "RT 01",
      role: "ADMIN",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Spoofed unverified admin email cannot create ADMIN profile
  const spoofDb = testEnv.authenticatedContext("spoof_uid", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  await assertFails(
    spoofDb.collection("users").doc("spoof_uid").set({
      userId: "spoof_uid",
      username: "spoof",
      fullName: "Spoof",
      phone: "0811",
      address: "RT 01",
      role: "ADMIN",
      verified: true,
      primaryAdmin: true,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bootstrapped primary admin with verified email succeeds
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    adminDb.collection("users").doc(ADMIN_UID).set({
      userId: ADMIN_UID,
      username: "admin",
      fullName: "Administrator Desa",
      phone: "081200000001",
      address: "Balai Desa Ukir",
      role: "ADMIN",
      verified: true,
      primaryAdmin: true,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice creates valid WARGA profile + directory entry
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "08123456789",
      fullName: "Alice Warga",
      phone: "08123456789",
      address: "Dusun Krajan, RT 01 / RW 04",
      role: "WARGA",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "08123456789",
      fullName: "Alice Warga",
      role: "WARGA",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice can update her own allowed fields, but cannot escalate role or add ghost fields
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      fullName: "Alice Updated",
      phone: "081299998888",
      updatedAt: pastDate(1000),
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      role: "ADMIN",
      updatedAt: pastDate(1000),
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      ghostField: "hack",
      updatedAt: pastDate(1000),
    })
  );

  // Bob cannot read Alice's private /users/{aliceUid} PII doc
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").where("userId", "==", ALICE_UID).get());

  // Bob CAN read non-PII user_directory with visibility == PUBLIC
  await assertSucceeds(bobDb.collection("user_directory").where("visibility", "==", "PUBLIC").get());
  // Unfiltered query on user_directory fails
  await assertFails(bobDb.collection("user_directory").get());

  // Primary admin promotes Alice to ADMIN, then cannot demote/delete primary admin
  await assertSucceeds(
    adminDb.collection("admins").doc(ALICE_UID).set({
      uid: ALICE_UID,
      grantedBy: ADMIN_UID,
      createdAt: pastDate(2000),
    })
  );
  await assertSucceeds(
    adminDb.collection("users").doc(ALICE_UID).update({
      role: "ADMIN",
      updatedAt: pastDate(1000),
    })
  );

  // Even promoted admin Alice CANNOT demote or delete primary admin
  await assertFails(
    aliceDb.collection("users").doc(ADMIN_UID).update({
      role: "WARGA",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(aliceDb.collection("users").doc(ADMIN_UID).delete());

  // Non-admin Bob CANNOT create an ADMIN profile for another user
  const newAdminUid = "new_admin_789";
  await assertFails(
    bobDb.collection("users").doc(newAdminUid).set({
      userId: newAdminUid,
      username: "sekdes",
      fullName: "Sekdes Desa",
      phone: "081277778888",
      address: "Balai Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Admin CAN create a new non-primary ADMIN account + directory + admin record + login alias
  await assertSucceeds(
    adminDb.collection("users").doc(newAdminUid).set({
      userId: newAdminUid,
      username: "sekdes",
      fullName: "Sekdes Desa",
      phone: "081277778888",
      address: "Balai Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("user_directory").doc(newAdminUid).set({
      userId: newAdminUid,
      username: "sekdes",
      fullName: "Sekdes Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("admins").doc(newAdminUid).set({
      uid: newAdminUid,
      grantedBy: ADMIN_UID,
      createdAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("login_aliases").doc("name_sekdes").set({
      userId: newAdminUid,
      authEmail: "081277778888@warga.desaukir.id",
      updatedAt: now,
    })
  );

  // Admin CANNOT spoof primaryAdmin: true when creating another admin account
  await assertFails(
    adminDb.collection("users").doc("spoof_primary_2").set({
      userId: "spoof_primary_2",
      username: "spoof2",
      fullName: "Spoof Primary",
      phone: "081266667777",
      address: "Balai Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: true,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Citizens & Letters: admin-only citizen registry and strict letter ownership", async () => {
  const now = pastDate();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Regular user CANNOT create or write citizens or citizen_directory
  await assertFails(
    aliceDb.collection("citizens").doc("cit_alice").set({
      userId: ALICE_UID,
      nik: "3502010101010001",
      noKk: "3502010101010002",
      name: "Alice Warga",
      address: "Krajan",
      rt: "01",
      rw: "04",
      familyRatio: "1 / 4",
      gender: "Perempuan",
      birthInfo: "Jepara, 01-01-1995",
      occupation: "Wiraswasta",
      religion: "Islam",
      bansosStatus: "Non-Bansos",
      verified: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("citizen_directory").doc("cit_alice").set({
      userId: ALICE_UID,
      name: "Alice Warga",
      address: "Krajan",
      rt: "01",
      rw: "04",
      familyRatio: "1 / 4",
      gender: "Perempuan",
      occupation: "Wiraswasta",
      religion: "Islam",
      bansosStatus: "Non-Bansos",
      verified: true,
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Admin creates official resident record in citizens + non-PII citizen_directory
  await assertSucceeds(
    adminDb.collection("citizens").doc("cit_1").set({
      userId: ADMIN_UID,
      nik: "3502010101010001",
      noKk: "3502010101010002",
      name: "Budi Santoso",
      address: "Krajan",
      rt: "01",
      rw: "04",
      familyRatio: "2 / 2",
      gender: "Laki-laki",
      birthInfo: "Jepara, 01-01-1990",
      occupation: "Petani",
      religion: "Islam",
      bansosStatus: "Non-Bansos",
      verified: true,
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("citizen_directory").doc("cit_1").set({
      userId: ADMIN_UID,
      name: "Budi Santoso",
      address: "Krajan",
      rt: "01",
      rw: "04",
      familyRatio: "2 / 2",
      gender: "Laki-laki",
      occupation: "Petani",
      religion: "Islam",
      bansosStatus: "Non-Bansos",
      verified: true,
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Non-admins CANNOT read sensitive /citizens PII docs or update/delete citizen_directory
  await assertFails(bobDb.collection("citizens").doc("cit_1").get());
  await assertFails(bobDb.collection("citizens").get());
  await assertFails(aliceDb.collection("citizens").where("userId", "==", ALICE_UID).get());
  await assertFails(bobDb.collection("citizen_directory").doc("cit_1").update({ name: "Hacked", updatedAt: pastDate(1000) }));
  await assertFails(bobDb.collection("citizen_directory").doc("cit_1").delete());

  // Non-admins CAN list non-PII citizen_directory with visibility == PUBLIC; Admin can read/list full /citizens
  await assertSucceeds(bobDb.collection("citizen_directory").where("visibility", "==", "PUBLIC").get());
  await assertFails(bobDb.collection("citizen_directory").get());
  await assertSucceeds(adminDb.collection("citizens").get());

  // Letters: Alice creates MENUNGGU letter; cannot self-approve
  await assertSucceeds(
    aliceDb.collection("letters").doc("let_1").set({
      userId: ALICE_UID,
      letterType: "Surat Pengantar KTP",
      purpose: "Perpanjangan KTP",
      citizenName: "Alice Warga",
      citizenNik: "3502010101010001",
      citizenAddress: "Krajan RT 01",
      status: "MENUNGGU",
      requestDate: "01/12/2026",
      letterNumber: "470/101/DS-UKIR/12/2026",
      adminNotes: "Menunggu verifikasi",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(bobDb.collection("letters").doc("let_1").get());
  await assertFails(aliceDb.collection("letters").doc("let_1").update({
    status: "SELESAI",
    updatedAt: pastDate(1000),
  }));
  await assertSucceeds(adminDb.collection("letters").doc("let_1").update({
    status: "SELESAI",
    adminNotes: "Disetujui",
    updatedAt: pastDate(1000),
  }));
});

test("Complaints, Replies & Public Village Data: query parity and admin controls", async () => {
  const now = pastDate();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  await assertSucceeds(
    aliceDb.collection("complaints").doc("comp_1").set({
      userId: ALICE_UID,
      title: "Jalan Rusak",
      description: "Mohon perbaikan jalan RT 01",
      authorName: "Alice Warga",
      date: "1/12/2026",
      status: "DIPROSES",
      category: "Infrastruktur",
      repliesCount: 0,
      imageUrl: "",
      authorAvatarUrl: "",
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Tampered future timestamp rejected
  await assertFails(
    aliceDb.collection("complaints").doc("comp_future").set({
      userId: ALICE_UID,
      title: "Future",
      description: "Test",
      authorName: "Alice",
      date: "1/12/2026",
      status: "DIPROSES",
      category: "Umum",
      repliesCount: 0,
      imageUrl: "",
      authorAvatarUrl: "",
      visibility: "PUBLIC",
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  await assertSucceeds(bobDb.collection("complaints").where("visibility", "==", "PUBLIC").get());
  await assertFails(bobDb.collection("complaints").get());

  // Bob can reply to complaint and notify Alice (owner) and Charlie (previous commenter)
  await assertSucceeds(
    bobDb.collection("complaints").doc("comp_1").collection("replies").doc("rep_1").set({
      userId: BOB_UID,
      senderName: "Bob Warga",
      senderRole: "WARGA",
      message: "Setuju segera diperbaiki",
      timestamp: "1/12/2026 10:00",
      imageUrl: "",
      senderAvatarUrl: "",
      replyToSender: "",
      replyToMessage: "",
      visibility: "PUBLIC",
      createdAt: pastDate(2000),
    })
  );
  await assertSucceeds(
    bobDb.collection("notifications").doc("notif_reply_owner").set({
      userId: BOB_UID,
      recipientUid: ALICE_UID,
      targetRole: "USER",
      title: "Tanggapan Laporan",
      message: "Bob Warga mengomentari pengaduan \"Jalan Rusak\": \"Setuju segera diperbaiki\"",
      timeAgo: "Baru saja",
      read: false,
      type: "COMPLAINT",
      referenceId: "comp_1",
      senderName: "Bob Warga",
      targetRecipient: `USER:${ALICE_UID}`,
      createdAt: pastDate(2000),
    })
  );
  await assertSucceeds(aliceDb.collection("notifications").where("recipientUid", "==", ALICE_UID).get());
  await assertFails(bobDb.collection("notifications").doc("notif_reply_owner").get());

  // Non-admin cannot create news/orphans/projects/bansos
  await assertFails(
    aliceDb.collection("news").doc("news_1").set({
      userId: ALICE_UID,
      title: "Fake News",
      content: "Test",
      category: "Umum",
      date: "1/12/2026",
      publisher: "Alice",
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    adminDb.collection("news").doc("news_1").set({
      userId: ADMIN_UID,
      title: "Kerja Bakti Desa Ukir",
      content: "Kerja bakti hari Minggu pukul 07.00",
      category: "Kegiatan",
      date: "1 Desember 2026",
      publisher: "Administrator Desa",
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("news").where("visibility", "==", "PUBLIC").get());
});

test("Chat Messages & Notifications: participant isolation", async () => {
  const now = pastDate();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext("charlie_789").firestore();

  await assertSucceeds(
    aliceDb.collection("chat_messages").doc("msg_1").set({
      senderId: ALICE_UID,
      recipientId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      senderName: "Alice Warga",
      recipientName: "Bob Warga",
      message: "Halo Pak Bob",
      timestamp: "1 Des 10.00",
      read: false,
      imageUrl: "",
      createdAt: now,
    })
  );

  await assertSucceeds(bobDb.collection("chat_messages").where("participants", "array-contains", BOB_UID).get());
  await assertSucceeds(bobDb.collection("chat_messages").doc("msg_1").update({ read: true }));
  await assertFails(charlieDb.collection("chat_messages").doc("msg_1").get());
  await assertFails(charlieDb.collection("chat_messages").where("participants", "array-contains", ALICE_UID).get());

  // Alice cannot create spoofed notifications targeting Bob
  await assertFails(
    aliceDb.collection("notifications").doc("notif_spoof").set({
      userId: ALICE_UID,
      recipientUid: BOB_UID,
      targetRole: "USER",
      title: "Spoof",
      message: "Hak Akses Diperbarui",
      timeAgo: "Baru saja",
      read: false,
      type: "ROLE_CHANGE",
      referenceId: BOB_UID,
      senderName: "Alice",
      targetRecipient: `USER:${BOB_UID}`,
      createdAt: now,
    })
  );

  // Notifications scoped by recipientUid / targetRole
  await assertSucceeds(
    aliceDb.collection("notifications").doc("notif_1").set({
      userId: ALICE_UID,
      recipientUid: ALICE_UID,
      targetRole: "USER",
      title: "Notif Pribadi",
      message: "Pesan uji",
      timeAgo: "Baru saja",
      read: false,
      type: "COMPLAINT",
      referenceId: "comp_1",
      senderName: "Alice",
      targetRecipient: "Alice",
      createdAt: now,
    })
  );
  await assertSucceeds(aliceDb.collection("notifications").where("recipientUid", "==", ALICE_UID).get());
  await assertFails(bobDb.collection("notifications").doc("notif_1").get());
});

test("Login Aliases: exact-key get allowed, list enumeration and cross-user overwrite denied", async () => {
  const now = pastDate();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Unauthenticated cannot create or list aliases
  await assertFails(unauthDb.collection("login_aliases").get());
  await assertFails(
    unauthDb.collection("login_aliases").doc("phone_08123456789").set({
      userId: ALICE_UID,
      authEmail: "08123456789@warga.desaukir.id",
      updatedAt: now,
    })
  );

  // Alice creates her own aliases
  await assertSucceeds(
    aliceDb.collection("login_aliases").doc("phone_08123456789").set({
      userId: ALICE_UID,
      authEmail: "08123456789@warga.desaukir.id",
      updatedAt: now,
    })
  );

  // Unauthenticated can fetch exact alias by ID, never list
  await assertSucceeds(unauthDb.collection("login_aliases").doc("phone_08123456789").get());
  await assertFails(unauthDb.collection("login_aliases").get());
  await assertFails(bobDb.collection("login_aliases").get());

  // Bob cannot hijack or overwrite Alice's alias
  await assertFails(
    bobDb.collection("login_aliases").doc("phone_08123456789").set({
      userId: BOB_UID,
      authEmail: "bob@evil.id",
      updatedAt: pastDate(1000),
    })
  );
  await assertFails(bobDb.collection("login_aliases").doc("phone_08123456789").delete());
});

test("Primary Admin Lock & Immutability: atomic first-claim (fresh & upgrade), no duplicate primary admin, and full protection against other admins", async () => {
  const now = pastDate();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext("charlie_789").firestore();
  const bootstrapEmailDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  // Unauthenticated cannot read or list app_config
  await assertFails(unauthDb.collection("app_config").doc("primary_admin").get());
  await assertFails(unauthDb.collection("app_config").get());
  await assertFails(aliceDb.collection("app_config").get());

  // Claiming primary admin WITHOUT atomic batch lock creation fails
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      username: "bob",
      fullName: "Bob Admin",
      phone: "081211112222",
      address: "Balai Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: true,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Alice starts as regular WARGA, then upgrades atomically to first Primary Admin
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice",
      fullName: "Alice Warga",
      phone: "08123456789",
      address: "RT 01",
      role: "WARGA",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).set({
      userId: ALICE_UID,
      username: "alice",
      fullName: "Alice Warga",
      role: "WARGA",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      visibility: "PUBLIC",
      createdAt: now,
      updatedAt: now,
    })
  );

  const claimTime = pastDate(2000);
  const aliceClaimBatch = aliceDb.batch();
  aliceClaimBatch.set(aliceDb.collection("app_config").doc("primary_admin"), {
    uid: ALICE_UID,
    createdAt: claimTime,
  });
  aliceClaimBatch.set(aliceDb.collection("admins").doc(ALICE_UID), {
    uid: ALICE_UID,
    grantedBy: ALICE_UID,
    createdAt: claimTime,
  });
  aliceClaimBatch.update(aliceDb.collection("users").doc(ALICE_UID), {
    role: "ADMIN",
    primaryAdmin: true,
    verified: true,
    updatedAt: claimTime,
  });
  aliceClaimBatch.update(aliceDb.collection("user_directory").doc(ALICE_UID), {
    role: "ADMIN",
    primaryAdmin: true,
    verified: true,
    updatedAt: claimTime,
  });
  await assertSucceeds(aliceClaimBatch.commit());

  // Signed-in user can read exact primary_admin doc to verify existence
  await assertSucceeds(bobDb.collection("app_config").doc("primary_admin").get());

  // Lock cannot be modified or deleted by anyone (even Alice)
  await assertFails(
    aliceDb.collection("app_config").doc("primary_admin").update({ uid: BOB_UID })
  );
  await assertFails(aliceDb.collection("app_config").doc("primary_admin").delete());

  // Second user (Charlie) and even hardcoded email user CANNOT claim Primary Admin once lock exists
  const charlieBatch = charlieDb.batch();
  charlieBatch.set(charlieDb.collection("app_config").doc("primary_admin"), {
    uid: "charlie_789",
    createdAt: pastDate(1000),
  });
  charlieBatch.set(charlieDb.collection("admins").doc("charlie_789"), {
    uid: "charlie_789",
    grantedBy: "charlie_789",
    createdAt: pastDate(1000),
  });
  await assertFails(charlieBatch.commit());

  await assertFails(
    bootstrapEmailDb.collection("users").doc(ADMIN_UID).set({
      userId: ADMIN_UID,
      username: "admin",
      fullName: "Admin Lain",
      phone: "081200000001",
      address: "Balai Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: true,
      avatarUrl: "",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Primary Admin Alice creates login alias for herself and promotes Bob to regular ADMIN
  await assertSucceeds(
    aliceDb.collection("login_aliases").doc("name_alice").set({
      userId: ALICE_UID,
      authEmail: "08123456789@warga.desaukir.id",
      updatedAt: claimTime,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      username: "bob",
      fullName: "Bob Admin",
      phone: "081211112222",
      address: "Balai Desa",
      role: "ADMIN",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      createdAt: claimTime,
      updatedAt: claimTime,
    })
  );
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(BOB_UID).set({
      userId: BOB_UID,
      username: "bob",
      fullName: "Bob Admin",
      role: "ADMIN",
      verified: true,
      primaryAdmin: false,
      avatarUrl: "",
      visibility: "PUBLIC",
      createdAt: claimTime,
      updatedAt: claimTime,
    })
  );
  await assertSucceeds(
    aliceDb.collection("admins").doc(BOB_UID).set({
      uid: BOB_UID,
      grantedBy: ALICE_UID,
      createdAt: claimTime,
    })
  );

  // Promoted Admin Bob CANNOT modify/demote/delete Primary Admin across users, user_directory, admins, or login_aliases
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      role: "WARGA",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      fullName: "Diubah Bob",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).delete());
  await assertFails(
    bobDb.collection("user_directory").doc(ALICE_UID).update({
      role: "WARGA",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(bobDb.collection("user_directory").doc(ALICE_UID).delete());
  await assertFails(bobDb.collection("admins").doc(ALICE_UID).delete());
  await assertFails(
    bobDb.collection("login_aliases").doc("name_alice").set({
      userId: ALICE_UID,
      authEmail: "hijack@evil.id",
      updatedAt: pastDate(500),
    })
  );
  await assertFails(bobDb.collection("login_aliases").doc("name_alice").delete());

  // Primary Admin Alice CAN edit her own profile details, but CANNOT unset primaryAdmin or change role/verified via self-update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      fullName: "Alice Kepala Desa",
      address: "Balai Desa Ukir",
      updatedAt: pastDate(400),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      primaryAdmin: false,
      updatedAt: pastDate(300),
    })
  );
});

test("Primary Admin Fresh Creation: new user claims lock + profile + directory + admins in one batch", async () => {
  const now = pastDate(2000);
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  const freshBatch = bobDb.batch();
  freshBatch.set(bobDb.collection("app_config").doc("primary_admin"), {
    uid: BOB_UID,
    createdAt: now,
  });
  freshBatch.set(bobDb.collection("admins").doc(BOB_UID), {
    uid: BOB_UID,
    grantedBy: BOB_UID,
    createdAt: now,
  });
  freshBatch.set(bobDb.collection("users").doc(BOB_UID), {
    userId: BOB_UID,
    username: "kepaladesa",
    fullName: "Kepala Desa Ukir",
    phone: "081288889999",
    address: "Balai Desa Ukir",
    role: "ADMIN",
    verified: true,
    primaryAdmin: true,
    avatarUrl: "",
    createdAt: now,
    updatedAt: now,
  });
  freshBatch.set(bobDb.collection("user_directory").doc(BOB_UID), {
    userId: BOB_UID,
    username: "kepaladesa",
    fullName: "Kepala Desa Ukir",
    role: "ADMIN",
    verified: true,
    primaryAdmin: true,
    avatarUrl: "",
    visibility: "PUBLIC",
    createdAt: now,
    updatedAt: now,
  });
  freshBatch.set(bobDb.collection("login_aliases").doc("name_kepala_desa_ukir"), {
    userId: BOB_UID,
    authEmail: "081288889999@warga.desaukir.id",
    updatedAt: now,
  });
  await assertSucceeds(freshBatch.commit());
});


