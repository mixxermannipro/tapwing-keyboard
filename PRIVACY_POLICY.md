# Privacy Policy — Tapwing Keyboard (`com.tapwing.keyboard`)

**Effective Date / Stand:** `2026-12-06` (Version `2.9.3`, `versionCode = 21`)
**Hosted Privacy Policy URL:** `https://tapwing-keyboard.mixxermannipropvp.workers.dev/privacy`
**Contact:** `mixxermannipropvp@gmail.com`

---

## English

### 1. Core Principle: On-Device First
Tapwing is designed so core keyboard functionality runs **100% locally on your device**:
- No advertisements, no behavioral analytics SDKs, no crash-reporting trackers, and no background keylogging uploads.
- Local typing, layout predictions, autocorrect, offline frequency dictionaries, camera OCR, and local rule-based writing assistance stay strictly on your device.

### 2. Storage Separation (Direct Boot DE vs. Credential-Encrypted CE Storage)
To protect sensitive user data when a device is locked after reboot (`Direct Boot`):
- **Device-Encrypted (DE) storage**: stores only non-sensitive keyboard configuration (active layout, height, theme preferences, feature toggles, consented provider IDs) so the keyboard can appear cleanly before first unlock.
- **Protected user-unlocked app storage (Credential-Encrypted / CE storage, readable only after device unlock and protected by Android's device file-based encryption)**: stores all personal and behavioral user data:
  - `PersonalProfileStorage`: personal profile fields (`name`, `birthDate`, `email`, `phone`, address, company, website), **additionally encrypted** via `AndroidKeyStore` AES-256-GCM
  - `SecureKeyStorage`: optional user API keys, **additionally encrypted** via hardware-backed `AndroidKeyStore` AES-256-GCM
  - `ClipboardStore`, `AdaptiveDictionaryStore`, and `TypingStatsStore`: clipboard history, learned vocabulary/bigrams/snippets, and local typing counters stored as plain JSON inside user-unlocked CE app storage protected by Android's device file-based encryption (**not** additionally encrypted via `AndroidKeyStore`; automatically migrated from legacy DE paths with zero-fill deletion of legacy files).

### 3. Sensitive Editors, OTP Protection & Opt-In Learning
- **Sensitive field guard (`SensitiveEditorGuard`)**: Tapwing automatically pauses profile learning, clipboard persistence, and typing stats in password fields, credit card/CVV fields, OTP/TAN/PIN inputs, and any editor requesting `IME_FLAG_NO_PERSONALIZED_LEARNING`.
- **OTP clipboard filter**: Detected 4–8 digit verification/OTP codes copied to the system clipboard are surfaced only ephemerally or excluded from persistent clipboard history.
- **Incognito mode**: Pauses all adaptive learning, typing stats, and clipboard recording.
- **Smart profile learning is Opt-In**: `smartProfileAutoLearn` defaults to **Off (`false`)** and requires explicit user confirmation before learning profile attributes locally. Previously learned entries can be inspected individually or cleared completely in **Settings -> Autofill & Profile**.

### 4. Permissions & Zero Storage Access
Tapwing declares only minimal permissions in `AndroidManifest.xml`:
- **`RECORD_AUDIO`**: Only requested when you activate voice dictation or run mic diagnostics.
- **`CAMERA`**: Only requested when you open live camera OCR (`ScanTextActivity`); text recognition runs on-device via ML Kit.
- **`VIBRATE`**: Used locally for optional keypress haptics.
- **`INTERNET`**: Used strictly for user-initiated downloads (SHA-256 & exact byte-size verified on-device speech models / offline dictionaries) or explicitly consented optional cloud AI requests.
- **Zero Photo/Gallery Permissions**: Tapwing **does not** declare `READ_MEDIA_IMAGES` or `READ_EXTERNAL_STORAGE`. Single-image OCR uses Android's System Photo Picker (`PickVisualMedia`).

### 5. Optional Cloud AI & Cloud Dictation (Explicit Per-Provider Consent)
- All cloud features (`CLOUD` dictation, `GEMINI_LIVE`, and cloud AI writing providers) are **disabled unless explicitly configured and consented** by you per provider (`consentedCloudProviders`).
- Before enabling or testing a cloud provider, Tapwing displays an in-app consent dialog linking to that provider's privacy policy. You can revoke any or all cloud consents anytime in **Settings -> Privacy & Cloud Consent**.
- Custom self-hosted endpoints disallow cleartext HTTP except strictly local loopback addresses (`localhost`, `127.0.0.1`, `::1`); all remote endpoints require HTTPS.
- During explicitly consented cloud dictation (outside private/incognito editors), Tapwing may pass non-sensitive vocabulary hints (learned dictionary words plus non-sensitive profile names/company/city—never passwords, OTPs, emails, phones, or payment data) to improve proper-noun spelling. Optional editor cursor context before the caret (`voiceCloudSendContext`) defaults to **Off (`false`)** and is never sent to cloud providers unless explicitly enabled and permitted by field privacy checks. On-device speech engines including optional Gemma 4 LiteRT-LM Audio-LLM models and ML Kit GenAI Prompt execute locally without uploading audio. Temporary audio WAV files are deleted immediately after transcription (or on dismissal/cancellation if retained transiently for one-tap Retry after a network failure).

### 6. Android Auto Backup (Restore After Reinstall)
- Tapwing uses Android Auto Backup (cloud backup to the user's Google Drive and device-to-device transfer) so your **settings, learned dictionary, typing statistics, and personal profile** survive uninstalling and reinstalling the app on the same account/device.
- **Never backed up:** downloaded local AI models (too large for the 25 MB backup quota; their selection is restored and the files re-download on demand), clipboard history and screenshots, caches, temporary audio, and LAN sync pairing keys (`tapwing_lan_sync_peers.json`).
- **API keys** are protected by the Android Keystore and are deleted with the app on uninstall. Only if you explicitly set a backup passphrase in **Settings -> Privacy**, keys are additionally stored encrypted with that passphrase (PBKDF2 + AES-GCM, never in plain text) in the backup; after a reinstall you re-enter the passphrase once to restore them. Without a passphrase, no key copies are part of the backup.
- You can disable Auto Backup for Tapwing at any time in the Android system settings (**Settings -> System -> Backup**); the encrypted backup copy is also removed when you clear the passphrase in-app.

### 7. Cloud-Free Local Wi-Fi Sync & Profile Export
- When you pair devices via QR code in **Settings -> Profiles & Wi-Fi Sync**, Tapwing syncs only non-secret settings directly inside your local Wi-Fi (`NsdManager` + private LAN TCP). **No cloud server, no account, and no internet upload** is ever involved; public IP addresses are refused by the transport layer.
- Pairing uses ECDH (P-256) and per-session AES-256-GCM encryption; peer secrets are encrypted at rest via `AndroidKeyStore`.
- Sync and JSON profile exports **strictly exclude** API keys, cloud provider consents, personal profile PII, clipboard history, and typed text. You can unpair any or all devices at any time.

### 8. Deletion & Contact
All local profile data, learned words, clipboard entries, stats, downloaded models, and API keys can be deleted individually inside Tapwing Settings or removed completely by uninstalling the app.
For privacy questions: `mixxermannipropvp@gmail.com`

---

## Deutsch

### 1. Grundprinzip: Verarbeitung lokal auf dem Gerät
Tapwing verarbeitet sämtliche Kernfunktionen **100 % lokal auf deinem Gerät**:
- Keine Werbung, keine Analyse-SDKs, kein Hintergrund-Upload von Eingaben.
- Tippen, Wortvorschläge, Autokorrektur, Offline-Wörterbücher, Kamera-OCR sowie regelbasierte Schreibhilfe und lokale KI-Modelle arbeiten vollständig offline.

### 2. Strikte Speichertrennung (Direct-Boot DE vs. Credential-Encrypted CE)
- **Device-Encrypted (DE) Speicher**: enthält ausschließlich unkritische Tastatur-Einstellungen (Sprachlayout, Höhe, Design, Schalter), damit die Tastatur nach einem Neustart sofort funktioniert.
- **Geschützter App-Speicher nach Entsperrung (Credential-Encrypted / CE-Speicher, erst nach dem Entsperren des Geräts lesbar und durch die Android-Dateiverschlüsselung des Geräts geschützt)**: enthält alle persönlichen und nutzungsbezogenen Daten:
  - `PersonalProfileStorage`: persönliche Profildaten (**zusätzlich verschlüsselt** mit `AndroidKeyStore` AES-256-GCM)
  - `SecureKeyStorage`: optionale eigene API-Schlüssel (**zusätzlich verschlüsselt** mit dem Hardware-gestützten `AndroidKeyStore` AES-256-GCM)
  - `ClipboardStore`, `AdaptiveDictionaryStore`, `TypingStatsStore`: Zwischenablage-Verlauf, gelerntes Wörterbuch/Kürzel und Tippstatistik liegen dort als Klartext-JSON im durch die Android-Dateiverschlüsselung geschützten App-Speicher und sind **nicht zusätzlich** über den `AndroidKeyStore` verschlüsselt. Eventuelle Altdaten aus DE-Pfaden werden beim Start einmalig in CE-Storage verschoben und überschrieben gelöscht.

### 3. Sensible Felder, OTP-Schutz & Opt-in-Lernen
- **Sensible Eingabefelder (`SensitiveEditorGuard`)**: Passwort-, Kreditkarten-, OTP-/TAN-/PIN-Felder sowie Felder mit `IME_FLAG_NO_PERSONALIZED_LEARNING` deaktivieren automatisch Profilerkennung, Tippstatistik und Zwischenablage-Speicherung.
- **Inkognito-Modus**: Pausiert Lernen, Statistik und Verlauf jederzeit manuell.
- **Opt-in für Smart-Fill-Lernen**: Automatische Profilerkennung ist standardmäßig **ausgeschaltet** und erfordert eine ausdrückliche Bestätigung. Gelernte Werte lassen sich jederzeit einsehen und restlos löschen.

### 4. Berechtigungen (Kein Medien-/Speicherzugriff)
- **`RECORD_AUDIO`**: nur nach Aktivierung von Spracheingabe/Mikrofon.
- **`CAMERA`**: nur für die Live-Kamera-Texterkennung (`ScanTextActivity`, lokal über ML Kit).
- **`VIBRATE`**: optionales Tasten-Feedback.
- **`INTERNET`**: ausschließlich für vom Nutzer ausgelöste, per **SHA-256 und Bytegröße verifizierte** Modell-/Wörterbuch-Downloads sowie explizit freigegebene Cloud-Anfragen.
- **`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` wurden vollständig entfernt.** Foto-OCR liest ausschließlich einzelne ausgewählte Bilder über die Android-Systemauswahl (`PickVisualMedia`).

### 5. Optionale Cloud-KI & Cloud-Diktat (Explizite Einwilligung je Anbieter)
- Cloud-Funktionen übertragen Text oder Audio **erst nach ausdrücklicher Opt-in-Zustimmung je Anbieter** und aktivem Abruf (inkl. sichtbarem Cloud-Badge in der Leiste).
- Unter **Einstellungen -> Datenschutz & Cloud-Einwilligung** kann jede Freigabe einzeln oder gesammelt sofort widerrufen werden.
- Klartext-HTTP ist ausschließlich für lokale Loopback-Adressen (`localhost`, `127.0.0.1`, `::1`) erlaubt; externe Endpunkte erfordern HTTPS.
- Beim ausdrücklich freigegebenen Cloud-Diktat (außerhalb privater/Inkognito-Felder) kann Tapwing unkritische Vokabelhinweise (gelernte Wörter sowie Vor-/Nachname, Firma, Ort – niemals Passwörter, OTPs, E-Mails, Telefonnummern oder Zahlungsdaten) zur besseren Schreibweise von Eigennamen mitsenden. Optionaler Editor-Kontext vor dem Cursor (`voiceCloudSendContext`) ist standardmäßig **ausgeschaltet (`false`)** und wird nie ohne ausdrückliche Aktivierung gesendet. Lokale Engines inklusive optionaler Gemma-4-Audio-LLMs (LiteRT-LM) und ML Kit GenAI Prompt arbeiten vollständig auf dem Gerät ohne Audio-Upload. Temporäre Audio-WAV-Dateien werden unmittelbar nach der Verarbeitung (bzw. bei vorübergehender Vorhaltung für einmaliges „Wiederholen" nach Netzwerkfehler beim Verwerfen oder Abbruch) gelöscht.

### 6. Android Auto-Backup (Wiederherstellung nach Neuinstallation)
- Tapwing nutzt Android Auto-Backup (Cloud-Backup ins Google Drive des Nutzers sowie Gerät-zu-Gerät-Übertragung), damit **Einstellungen, gelerntes Wörterbuch, Tippstatistik und persönliches Profil** eine Deinstallation und Neuinstallation auf demselben Konto/Gerät überleben.
- **Niemals im Backup:** heruntergeladene lokale KI-Modelle (zu groß für das 25-MB-Backup-Limit; ihre Auswahl wird wiederhergestellt, die Dateien bei Bedarf neu geladen), Zwischenablage-Verlauf und Screenshots, Caches, temporäre Audio-Dateien sowie lokale WLAN-Sync-Schlüssel (`tapwing_lan_sync_peers.json`).
- **API-Schlüssel** sind durch den AndroidKeyStore geschützt und werden bei Deinstallation mit der App gelöscht. Nur wenn du unter **Einstellungen -> Datenschutz** ausdrücklich eine Backup-Passphrase festlegst, werden Schlüssel zusätzlich mit dieser Passphrase verschlüsselt (PBKDF2 + AES-GCM, niemals im Klartext) im Backup gespeichert; nach einer Neuinstallation gibst du die Passphrase einmal ein, um sie wiederherzustellen. Ohne Passphrase sind keine Schlüsselkopien Teil des Backups.
- Du kannst Auto-Backup für Tapwing jederzeit in den Android-Systemeinstellungen (**Einstellungen -> System -> Backup**) deaktivieren; die verschlüsselte Sicherungskopie wird außerdem entfernt, wenn du die Passphrase in der App löschst.

### 7. Cloud-freier lokaler WLAN-Sync & Profil-Export
- Wenn du zwei eigene Geräte per QR-Code unter **Einstellungen -> Profile & WLAN-Sync** koppelst, gleicht Tapwing ausschließlich unkritische Tastatur-Einstellungen direkt im lokalen WLAN ab (`NsdManager` + privates LAN-TCP). Es gibt **keinen Cloud-Server, kein Konto und keinen Internet-Upload**; öffentliche IP-Adressen werden technisch blockiert.
- Die Übertragung ist per ECDH (P-256) und AES-256-GCM Ende-zu-Ende-verschlüsselt; Kopplungsschlüssel liegen zusätzlich im `AndroidKeyStore` geschützt und werden nicht per Auto-Backup hochgeladen.
- Sync und Profil-Exporte schließen **API-Schlüssel, Cloud-Einwilligungen, persönliche Profildaten (PII), Zwischenablage und getippte Texte** strikt aus.

### 8. Löschung & Kontakt
Alle gespeicherten Daten können direkt in den Tapwing-Einstellungen oder durch Deinstallation der App vollständig gelöscht werden.
Datenschutz-Kontakt: `mixxermannipropvp@gmail.com` • Online unter: `https://tapwing-keyboard.mixxermannipropvp.workers.dev/privacy`
