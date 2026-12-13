# Profiles & Cloud-Free Local Wi-Fi Sync (`docs/profile-sync.md`)

Tapwing lets you transfer and synchronize all non-secret keyboard settings across devices without a cloud server or account.

## 1. Settings Profile Schema (`schemaVersion = 2`)

- Managed by [`SettingsBackupCodec`](../app/src/main/java/com/tapwing/keyboard/data/SettingsBackupCodec.kt) and stored locally by [`SettingsProfileStore`](../app/src/main/java/com/tapwing/keyboard/data/SettingsProfileStore.kt) (`tapwing_saved_profiles.json` in user-unlocked CE storage).
- **Included:** all non-secret `TapwingPrefs` settings (active & enabled locales, UI language, layout, scale/height/lift, quick bar order, theme/dark/glass preferences, autocorrect/glide/learning/math/clipboard preferences, search engine preference, dictation processing & cleanup settings, writing aid model selection, emoji scale).
- **Backward Compatibility:** legacy `schemaVersion = 1` flat JSON exports continue to import cleanly; unknown fields are ignored and numeric values are clamped to safe bounds.
- **Strictly Excluded (never exported, synced, or overwritten):**
  - API keys (`SecureKeyStorage`)
  - Cloud provider consents (`consentedCloudProviders`)
  - Personal profile PII (`personalProfile`, `snippetUserName`, `snippetUserEmail`)
  - Clipboard history, learned dictionaries, and typed text
- **Optional Passphrase Encryption:** [`ProfileEncryptionCodec`](../app/src/main/java/com/tapwing/keyboard/data/ProfileEncryptionCodec.kt) wraps exported profile JSON in `PBKDF2WithHmacSHA256` (`120,000` iterations, 16-byte random salt) + `AES-256-GCM`.
- **Safe Import Preview:** Before applying any file or saved profile, `SettingsBackupCodec.diffSettings` displays every setting that will change so nothing is overwritten silently.

## 2. Cloud-Free Local Wi-Fi Sync (`com.tapwing.keyboard.sync.*`)

1. **QR Pairing (`SyncQrScannerActivity` + `QrCodeCodec` + `SyncPairingUri`):**
   - Uses pure-Java ZXing Core (`Apache-2.0`) and CameraX.
   - QR payload `tapwing-sync://v1?...` exchanges device ID, name, ephemeral LAN IP/port, P-256 public key, and a short-lived (5-minute) single-use token.
   - Both devices perform ECDH (`secp256r1`) + HKDF-SHA256 (`tapwing-lan-sync-v1`) to derive a 256-bit shared peer secret, encrypted at rest inside `SyncPeerStore` (`tapwing_lan_sync_peers.json`) via `AndroidKeyStore` AES-256-GCM (excluded from Auto Backup).
2. **LAN-Only Transport (`LanSyncTransport` + `LanSyncManager`):**
   - Discovers paired peers on the same Wi-Fi via Android `NsdManager` (`_tapwingsync._tcp.`) with direct last-known LAN IP fallback when multicast is restricted.
   - Enforces `LanSyncTransport.isPrivateLanOrLoopback`: only RFC 1918, IPv6 ULA (`fc00::/7`), link-local, and loopback addresses are accepted; public IPs are unconditionally rejected.
   - Every sync session negotiates mutual HMAC-SHA256 nonces and encrypts state with per-session HKDF-SHA256 keys under AES-256-GCM.
3. **Conflict Resolution (`SyncStateEngine`):**
   - Per-field Last-Write-Wins (LWW) timestamps with deterministic `deviceId` tie-breaking so non-overlapping edits on two devices are both preserved and offline devices catch up automatically upon reconnecting.
