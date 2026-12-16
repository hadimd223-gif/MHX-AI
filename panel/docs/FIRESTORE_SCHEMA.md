# Firestore schema

All writes to privileged collections are server-side only.

## `licenses/{licenseId}`
```json
{
  "keyHash": "sha256(normalized-key)",
  "tier": "basic | medium | advance",
  "status": "active | revoked",
  "createdAt": "server timestamp",
  "expiresAt": "timestamp or null",
  "master": false,
  "boundDeviceHash": "sha256(uid + ':' + appScopedDeviceId) or null",
  "boundUid": "Firebase UID or null",
  "pausedRemainingMs": 0,
  "pausedAt": null,
  "label": "optional admin note"
}
```

## `users/{uid}`
```json
{
  "tier": "basic",
  "licenseId": "document id",
  "deviceHash": "sha256 value",
  "lastSeenAt": "timestamp",
  "createdAt": "server timestamp"
}
```

## `publicConfig/main`
```json
{
  "maintenance": false,
  "maintenanceMessage": "Temporarily unavailable",
  "freeKeyShortenerUrl": "https://example.com/...",
  "telegramUsername": "mhx_support",
  "links": [
    {"label": "Telegram Channel", "url": "https://t.me/example"},
    {"label": "Support", "url": "https://t.me/example"}
  ],
  "minimumAppVersion": 1
}
```

## `buttonConfigs/{buttonId}`
```json
{
  "title": "Managed File A",
  "description": "Optional description",
  "tier": "basic",
  "enabled": true,
  "maintenance": false,
  "storagePath": "managed-files/file-a.bin",
  "targetRelativePath": "profiles/file-a.bin",
  "sha256": "hex digest",
  "autoRestoreSeconds": 0,
  "updatedAt": "server timestamp"
}
```
`targetRelativePath` is interpreted only beneath `/data/local/tmp/mhx-managed/`.

## `packages/{packageId}`
```json
{
  "title": "7 Days",
  "days": 7,
  "price": "৳100",
  "description": "7-day access",
  "enabled": true,
  "sortOrder": 2
}
```

## `appVersions/{versionCode}`
```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "minimumSupportedVersion": 1,
  "changelog": "Bug fixes and improvements",
  "apkUrl": "https://.../app-release.apk",
  "sha256": "APK SHA-256",
  "publishedAt": "server timestamp"
}
```

## `redemptions/{id}` and `auditLogs/{id}`
Created only by Cloud Functions. Store shortener verification IDs, user IDs, outcomes, and timestamps. Do not store plaintext license keys; return a newly generated key once to the intended user.
