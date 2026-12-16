import { initializeApp } from "firebase-admin/app";
import { getFirestore, FieldValue, Timestamp } from "firebase-admin/firestore";
import { createHash, randomBytes } from "crypto";
import { onCall, HttpsError } from "firebase-functions/v2/https";
import { defineSecret } from "firebase-functions/params";

initializeApp();
const db = getFirestore();
const shortenerSecret = defineSecret("SHORTENER_CALLBACK_SECRET");

const hash = (value: string) => createHash("sha256").update(value).digest("hex");
const requireAuth = (request: any) => {
  if (!request.auth) throw new HttpsError("unauthenticated", "Sign in first.");
  return request.auth.uid as string;
};
const requireAdmin = (request: any) => {
  const uid = requireAuth(request);
  if (request.auth?.token?.admin !== true) throw new HttpsError("permission-denied", "Admin access required.");
  return uid;
};

export const validateLicense = onCall(async (request) => {
  const uid = requireAuth(request);
  const key = String(request.data?.licenseKey ?? "").trim().toUpperCase();
  const deviceId = String(request.data?.deviceId ?? "");
  if (key.length < 8 || key.length > 128 || !deviceId || deviceId.length > 256) {
    throw new HttpsError("invalid-argument", "Invalid license or device identifier.");
  }

  const config = await db.doc("publicConfig/main").get();
  if (config.data()?.maintenance === true) throw new HttpsError("unavailable", "Maintenance mode is active.");

  const keyHash = hash(key);
  const snap = await db.collection("licenses").where("keyHash", "==", keyHash).limit(1).get();
  if (snap.empty) throw new HttpsError("permission-denied", "License not found.");
  const doc = snap.docs[0];
  const license = doc.data();
  if (license.status !== "active") throw new HttpsError("permission-denied", "License is disabled.");

  const now = Date.now();
  if (!license.master && license.expiresAt && (license.expiresAt as Timestamp).toMillis() <= now) {
    throw new HttpsError("permission-denied", "License expired.");
  }

  const deviceHash = hash(`${uid}:${deviceId}`);
  if (license.boundDeviceHash && license.boundDeviceHash !== deviceHash) {
    throw new HttpsError("permission-denied", "This key is already bound to another device.");
  }

  await db.runTransaction(async tx => {
    const fresh = await tx.get(doc.ref);
    const current = fresh.data()!;
    if (current.boundDeviceHash && current.boundDeviceHash !== deviceHash) {
      throw new HttpsError("permission-denied", "Device binding conflict.");
    }
    tx.update(doc.ref, { boundDeviceHash: deviceHash, boundUid: uid, lastUsedAt: FieldValue.serverTimestamp() });
    tx.set(db.doc(`users/${uid}`), {
      tier: current.tier, licenseId: doc.id, deviceHash,
      lastSeenAt: FieldValue.serverTimestamp()
    }, { merge: true });
  });

  return { ok: true, tier: license.tier, master: license.master === true };
});

// Shortener providers must call this function through a trusted signed callback integration.
// This endpoint intentionally does not trust a client saying "I completed the shortener".
export const issueFreeKey = onCall({ secrets: [shortenerSecret] }, async (request) => {
  const uid = requireAuth(request);
  const callbackToken = String(request.data?.callbackToken ?? "");
  const deviceId = String(request.data?.deviceId ?? "");
  if (!callbackToken || !deviceId) throw new HttpsError("invalid-argument", "Verified callback token required.");
  // Replace this integration point with provider-specific signature/nonce verification.
  // The placeholder secret comparison is not a substitute for a signed callback verifier.
  if (callbackToken.length < 24 || !shortenerSecret.value()) {
    throw new HttpsError("permission-denied", "Shortener verification is not configured.");
  }
  throw new HttpsError("failed-precondition", "Connect a provider-specific signed callback verifier before enabling free keys.");
});

export const adminCreateLicense = onCall(async (request) => {
  requireAdmin(request);
  const tier = String(request.data?.tier ?? "basic");
  const days = Number(request.data?.days ?? 0);
  const master = request.data?.master === true;
  if (!["basic", "medium", "advance"].includes(tier)) throw new HttpsError("invalid-argument", "Invalid tier.");
  if (!master && (!Number.isInteger(days) || days < 1 || days > 3650)) throw new HttpsError("invalid-argument", "Validity must be 1–3650 days.");
  const key = `MHX-${randomBytes(12).toString("hex").toUpperCase()}`;
  const expiresAt = master ? null : Timestamp.fromMillis(Date.now() + days * 86400000);
  const ref = await db.collection("licenses").add({
    keyHash: hash(key), tier, status: "active", master, expiresAt,
    boundDeviceHash: null, boundUid: null, createdAt: FieldValue.serverTimestamp()
  });
  await db.collection("auditLogs").add({
    action: "license_created", licenseId: ref.id, tier, master,
    actorUid: request.auth!.uid, createdAt: FieldValue.serverTimestamp()
  });
  return { key, licenseId: ref.id };
});

export const adminResetDevice = onCall(async (request) => {
  requireAdmin(request);
  const licenseId = String(request.data?.licenseId ?? "");
  if (!licenseId) throw new HttpsError("invalid-argument", "licenseId required.");
  await db.doc(`licenses/${licenseId}`).update({ boundDeviceHash: null, boundUid: null });
  return { ok: true };
});

export const adminSetMaintenance = onCall(async (request) => {
  requireAdmin(request);
  const enabled = request.data?.enabled === true;
  await db.doc("publicConfig/main").set({
    maintenance: enabled,
    maintenanceMessage: String(request.data?.message ?? "Temporarily unavailable"),
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });
  return { ok: true };
});

export const adminUpsertButton = onCall(async (request) => {
  requireAdmin(request);
  const id = String(request.data?.id ?? "");
  const data = request.data?.config;
  if (!/^[A-Za-z0-9_-]{2,64}$/.test(id) || !data || typeof data !== "object") {
    throw new HttpsError("invalid-argument", "Invalid button configuration.");
  }
  if (!["basic", "medium", "advance"].includes(data.tier)) throw new HttpsError("invalid-argument", "Invalid tier.");
  const relative = String(data.targetRelativePath ?? "");
  if (!relative || relative.startsWith("/") || relative.includes("..")) throw new HttpsError("invalid-argument", "Target must be a safe relative path.");
  await db.doc(`buttonConfigs/${id}`).set({
    title: String(data.title ?? "Managed action").slice(0, 60),
    description: String(data.description ?? "").slice(0, 240),
    tier: data.tier, enabled: data.enabled === true, maintenance: data.maintenance === true,
    storagePath: String(data.storagePath ?? ""), targetRelativePath: relative,
    sha256: String(data.sha256 ?? ""), autoRestoreSeconds: Math.max(0, Math.min(86400, Number(data.autoRestoreSeconds ?? 0))),
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });
  return { ok: true };
});

export const adminUpsertPackage = onCall(async (request) => {
  requireAdmin(request);
  const id = String(request.data?.id ?? "");
  const p = request.data?.package;
  if (!/^[A-Za-z0-9_-]{2,64}$/.test(id) || !p) throw new HttpsError("invalid-argument", "Invalid package.");
  await db.doc(`packages/${id}`).set({
    title: String(p.title ?? "").slice(0, 60),
    days: Math.max(1, Math.min(3650, Number(p.days ?? 1))),
    price: String(p.price ?? "").slice(0, 40),
    description: String(p.description ?? "").slice(0, 240),
    enabled: p.enabled === true,
    sortOrder: Number(p.sortOrder ?? 0),
    updatedAt: FieldValue.serverTimestamp()
  }, { merge: true });
  return { ok: true };
});
