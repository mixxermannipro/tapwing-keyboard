# Privacy Policy — Tapwing Keyboard (`com.tapwing.keyboard`)

**Effective Date / Stand:** `2026-12-13` (Version `2.9.9`, `versionCode = 27`)
**Hosted Privacy Policy URL:** `https://tapwing-keyboard.mixxermannipropvp.workers.dev/privacy`
**Contact:** `mixxermannipropvp@gmail.com`

---

## English

### 1. Core Principle: On-Device First
Tapwing is designed so core keyboard functionality runs **100% locally on your device**:
- No advertisements, no behavioral analytics SDKs, no crash-reporting trackers, and no background keylogging uploads.
- Local typing, layout predictions, autocorrect, offline frequency dictionaries, camera OCR, and local rule-based writing assistance stay strictly on your device.

### 2. Storage Separation & Strong Encryption at Rest
To protect sensitive user data both when locked (`Direct Boot`) and at rest:
- **Device-Encrypted (DE) storage**: stores only non-sensitive keyboard configuration (active layout, height, theme preferences, feature toggles, consented provider IDs) so the keyboard can appear cleanly before first unlock.
- **Credential-Encrypted (CE) storage + Android Keystore AES-256-GCM**: all personal and behavioral user data is readable only after device unlock AND additionally encrypted on disk via `AndroidKeyStore` **AES-256-GCM** (using hardware **StrongBox** when supported, with automatic TEE fallback):
  - `PersonalProfileStorage`: personal profile fields (`name`, `birthDate`, `email`, `phone`, address, company, website)
  - `SecureKeyStorage`: optional user API keys (decrypted cache cleared from memory on `ACTION_SCREEN_OFF` and service destroy)
  - `ClipboardStore`: clipboard history & OCR clip metadata
  - `AdaptiveDictionaryStore`: learned vocabulary, bigrams/trigrams, snippets, and shortcuts
  - `TypingStatsStore`: local typing statistics
  - `CloudTransparencyLog`: local metadata-only log of outgoing cloud requests

### 3. Sensitive Editors, OTP Protection & Opt-In Learning
- **Sensitive field guard (`SensitiveEditorGuard`)**: Tapwing automatically pauses profile learning, clipboard persistence, and typing stats in password fields, credit card/CVV fields, OTP/TAN/PIN inputs, and any editor requesting `IME_FLAG_NO_PERSONALIZED_LEARNING`.
- **OTP clipboard filter**: Detected 4–8 digit verification/OTP codes copied to the system clipboard are surfaced only ephemerally or excluded from persistent clipboard history.
- **Incognito mode**: Pauses all adaptive learning, typing stats, and clipboard recording.
- **Granular privacy toggles**: In **Settings -> Privacy**, you can independently enable/disable local word learning, per-app tone learning, and local clipboard saving.
- **Smart profile learning is Opt-In**: `smartProfileAutoLearn` defaults to **Off (`false`)** and requires explicit user confirmation before learning profile attributes locally. Previously learned entries can be inspected individually or cleared completely in **Settings -> Autofill & Profile**.

### 4. Permissions, Downloads & Quick Search Choice
Tapwing declares only minimal permissions in `AndroidManifest.xml`:
- **`RECORD_AUDIO`**: Only requested when you activate voice dictation or run mic diagnostics.
- **`CAMERA`**: Only requested when you open live camera OCR (`ScanTextActivity`); text recognition runs on-device via ML Kit.
- **`VIBRATE`**: Used locally for optional keypress haptics.
- **`INTERNET`**: Used strictly for user-initiated downloads (**SHA-256 and exact byte-size verified** on-device speech models / offline dictionaries) or explicitly consented optional cloud AI requests.
- **Zero Photo/Gallery Permissions**: Tapwing **does not** declare `READ_MEDIA_IMAGES` or `READ_EXTERNAL_STORAGE`. Single-image OCR uses Android's System Photo Picker (`PickVisualMedia`).
- **Quick Search first-use choice**: On first open of Quick Search, Tapwing asks you to choose your preferred search engine (e.g., DuckDuckGo, Startpage, Brave Search, Ecosia, Bing, or Google) instead of silently defaulting to Google.

### 5. Optional Cloud AI, Cloud Dictation & Transparency Log
- All cloud features (`CLOUD` dictation, `GEMINI_LIVE`, and cloud AI writing providers) are **disabled unless explicitly configured and consented** by you per provider (`consentedCloudProviders`).
- Before enabling or testing a cloud provider, Tapwing displays an in-app consent dialog linking to that provider's privacy policy. You can revoke any or all cloud consents anytime in **Settings -> Privacy**.
- Custom self-hosted endpoints disallow cleartext HTTP except strictly local loopback addresses (`localhost`, `127.0.0.1`, `::1`); remote endpoints require HTTPS and display an explicit confirmation warning before saving.
- **No implicit context or vocabulary leakage to cloud dictation**:
  - `voiceCloudSendContext` (cursor context before caret) defaults to **Off (`false`)**.
  - `voiceCloudSendVocabulary` (sending learned words/profile names as hints to cloud dictation or cloud cleanup) also defaults to **Off (`false`)** and is a separate explicit opt-in. Neither is ever sent in private/incognito/no-personalized-learning editors.
- **Local Transparency Log**: Tapwing keeps an encrypted 50-entry local log recording only timestamp, provider, and request type (never text, audio, or keys) whenever a cloud request runs. View or clear it anytime in **Settings -> Privacy**.
- On-device speech engines including optional Gemma 4 LiteRT-LM Audio-LLM models and ML Kit GenAI Prompt execute locally without uploading audio. Temporary audio WAV files are deleted immediately after transcription (or on dismissal/cancellation if retained transiently for one-tap Retry after a network failure).

### 6. Android Auto Backup (Transparent & Settings-Only Option)
- By default, Android Auto Backup (cloud backup to the user's Google Drive and device-to-device transfer) backs up your **settings** and your **Keystore-encrypted local files** (`AdaptiveDictionaryStore`, `TypingStatsStore`, `PersonalProfileStorage`) so they survive uninstalling and reinstalling on the same account/device.
- In **Settings -> Privacy**, you can enable **Limit Android backup to settings only** (`TapwingBackupAgent`) so only keyboard preferences (`tapwing_preferences.preferences_pb`) are backed up, or jump directly to **Android Backup Settings** to disable Auto Backup completely.
- **Never backed up:** downloaded local AI models (too large for the 25 MB quota), clipboard history and screenshots, transparency log, caches, temporary audio, and LAN sync pairing keys (`tapwing_lan_sync_peers.json`).
- **API keys** are protected by Android Keystore and deleted on uninstall. Only if you explicitly set a **backup passphrase (min. 12 characters)** in **Settings -> Privacy** are encrypted backup copies (`PBKDF2WithHmacSHA256` + `AES-256-GCM`) included in Auto Backup. Without a passphrase, no key copies are backed up.

### 7. Cloud-Free Local Wi-Fi Sync & Profile Export
- When you pair devices via QR code in **Settings -> Profiles & Wi-Fi Sync**, Tapwing syncs only non-secret settings directly inside your local Wi-Fi (`NsdManager` + private LAN TCP). **No cloud server, no account, and no internet upload** is ever involved; public IP addresses are refused by the transport layer.
- Pairing uses ECDH (P-256) and per-session AES-256-GCM encryption; peer secrets are encrypted at rest via `AndroidKeyStore`.
- Sync and JSON profile exports **strictly exclude** API keys, cloud provider consents, personal profile PII, clipboard history, and typed text. You can unpair any or all devices at any time.

### 8. One-Tap Full Data Wipe & Contact
In **Settings -> Privacy -> Delete all local data**, you can permanently wipe your profile, learned dictionary, clipboard history, typing stats, API keys, escrow backup copies, transparency log, and cloud consents in one step (or uninstall the app).
For privacy questions: `mixxermannipropvp@gmail.com`

---

## Deutsch

### 1. Grundprinzip: Verarbeitung lokal auf dem Gerät
Tapwing verarbeitet sämtliche Kernfunktionen **100 % lokal auf deinem Gerät**:
- Keine Werbung, keine Analyse-SDKs, keine Absturz-Tracker, kein Hintergrund-Upload von Eingaben.
- Tippen, Wortvorschläge, Autokorrektur, Offline-Wörterbücher, Kamera-OCR sowie regelbasierte Schreibhilfe und lokale KI-Modelle arbeiten vollständig offline.

### 2. Strikte Speichertrennung & starke Verschlüsselung im Speicher
- **Device-Encrypted (DE) Speicher**: enthält ausschließlich unkritische Tastatur-Einstellungen (Sprachlayout, Höhe, Design, Schalter), damit die Tastatur nach einem Neustart sofort funktioniert.
- **Geschützter App-Speicher nach Entsperrung (Credential-Encrypted / CE) + `AndroidKeyStore` AES-256-GCM**: Sämtliche persönlichen und nutzungsbezogenen Daten sind erst nach Geräteentsperrung lesbar UND zusätzlich im App-Speicher mit **`AndroidKeyStore` AES-256-GCM** verschlüsselt (Hardware-**StrongBox**, sofern unterstützt, sonst TEE-Fallback):
  - `PersonalProfileStorage`: persönliche Profildaten (`Name`, `Geburtsdatum`, `E-Mail`, `Telefon`, Adresse, Firma, Website)
  - `SecureKeyStorage`: optionale eigene API-Schlüssel (Klartext-Cache im Arbeitsspeicher wird bei `ACTION_SCREEN_OFF` und Beenden gelöscht)
  - `ClipboardStore`: Zwischenablage-Verlauf und OCR-Metadaten
  - `AdaptiveDictionaryStore`: gelernte Wörter, Bigramme/Trigramme, Snippets und Kürzel
  - `TypingStatsStore`: lokale Tippstatistik
  - `CloudTransparencyLog`: lokales, reines Metadaten-Protokoll ausgehender Cloud-Anfragen

### 3. Sensible Felder, OTP-Schutz & Opt-in-Lernen
- **Sensible Eingabefelder (`SensitiveEditorGuard`)**: Passwort-, Kreditkarten-, OTP-/TAN-/PIN-Felder sowie Felder mit `IME_FLAG_NO_PERSONALIZED_LEARNING` deaktivieren automatisch Profilerkennung, Tippstatistik und Zwischenablage-Speicherung.
- **Inkognito-Modus**: Pausiert Lernen, Statistik und Verlauf jederzeit manuell.
- **Einzelne Datenschutz-Schalter**: Unter **Einstellungen -> Datenschutz** lassen sich lokales Wortlernen, Pro-App-Tonfall-Lernen und Zwischenablage-Speicherung getrennt ein- und ausschalten.
- **Opt-in für Smart-Fill-Lernen**: Automatische Profilerkennung ist standardmäßig **ausgeschaltet** und erfordert eine ausdrückliche Bestätigung. Gelernte Werte lassen sich jederzeit einsehen und restlos löschen.

### 4. Berechtigungen, verifizierte Downloads & Suchmaschinen-Wahl
- **`RECORD_AUDIO`**: nur nach Aktivierung von Spracheingabe/Mikrofon.
- **`CAMERA`**: nur für die Live-Kamera-Texterkennung (`ScanTextActivity`, lokal über ML Kit).
- **`VIBRATE`**: optionales Tasten-Feedback.
- **`INTERNET`**: ausschließlich für vom Nutzer ausgelöste, per **SHA-256 und exakter Bytegröße verifizierte** Modell-/Wörterbuch-Downloads sowie explizit freigegebene Cloud-Anfragen.
- **`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` wurden vollständig entfernt.** Foto-OCR liest ausschließlich einzelne ausgewählte Bilder über die Android-Systemauswahl (`PickVisualMedia`).
- **Suchmaschinen-Wahl beim ersten Start**: Beim ersten Öffnen der Schnellsuche fragt Tapwing aktiv nach deiner bevorzugten Suchmaschine (z. B. DuckDuckGo, Startpage, Brave Search, Ecosia, Bing oder Google), statt stillschweigend Google vorauszuwählen.

### 5. Optionale Cloud-KI, Cloud-Diktat & Transparenz-Protokoll
- Cloud-Funktionen übertragen Text oder Audio **erst nach ausdrücklicher Opt-in-Zustimmung je Anbieter** und aktivem Abruf (inkl. sichtbarem Cloud-Badge in der Leiste).
- Unter **Einstellungen -> Datenschutz** kann jede Freigabe einzeln oder gesammelt sofort widerrufen werden.
- Klartext-HTTP ist ausschließlich für lokale Loopback-Adressen (`localhost`, `127.0.0.1`, `::1`) erlaubt; externe Endpunkte erfordern HTTPS und zeigen vor dem Speichern einen ausdrücklichen Warnhinweis.
- **Kein stilles Senden von Kontext oder gelernten Wörtern ans Cloud-Diktat**:
  - `voiceCloudSendContext` (Editor-Kontext vor dem Cursor) ist standardmäßig **ausgeschaltet (`false`)**.
  - `voiceCloudSendVocabulary` (Übertragung gelernter Wörter/Profilnamen an Cloud-Diktat oder Cloud-Glättung) ist ebenfalls standardmäßig **ausgeschaltet (`false`)** und ein eigenes Opt-in. In privaten oder Inkognito-Feldern werden weder Kontext noch Vokabeln übertragen.
- **Lokales Transparenz-Protokoll**: Tapwing führt lokal ein verschlüsseltes 50-Einträge-Protokoll mit ausschließlich Zeitstempel, Anbieter und Anfragetyp (niemals Text, Audio oder Schlüssel). Es lässt sich unter **Einstellungen -> Datenschutz** einsehen und leeren.
- Lokale Engines inklusive optionaler Gemma-4-Audio-LLMs (LiteRT-LM) und ML Kit GenAI Prompt arbeiten vollständig auf dem Gerät ohne Audio-Upload. Temporäre Audio-WAV-Dateien werden unmittelbar nach der Verarbeitung (bzw. bei vorübergehender Vorhaltung für einmaliges „Wiederholen" nach Netzwerkfehler beim Verwerfen oder Abbruch) gelöscht.

### 6. Android Auto-Backup (Transparent & Nur-Einstellungen-Modus)
- Standardmäßig sichert Android Auto-Backup deine **Einstellungen** sowie die **App-intern gespeicherten Dateien** (`AdaptiveDictionaryStore`, `TypingStatsStore`, `PersonalProfileStorage`) über Google Drive bzw. Gerät-zu-Gerät-Übertragung.
- Unter **Einstellungen -> Datenschutz** kannst du **Android-Backup auf Einstellungen beschränken** aktivieren (`TapwingBackupAgent`), sodass nur noch die Tastatur-Einstellungen gesichert werden, oder direkt die **Android-Backup-Einstellungen** öffnen.
- **Niemals im Backup:** heruntergeladene lokale KI-Modelle (über 25 MB), Zwischenablage-Verlauf, Screenshots, Transparenz-Protokoll, Caches, temporäre Audio-Dateien sowie lokale WLAN-Sync-Schlüssel (`tapwing_lan_sync_peers.json`).
- **API-Schlüssel** liegen im `AndroidKeyStore` und werden bei Deinstallation gelöscht. Nur wenn du eine **Backup-Passphrase (mind. 12 Zeichen)** festlegst, werden verschlüsselte Sicherungskopien (`PBKDF2WithHmacSHA256` + `AES-256-GCM`) gesichert. Ohne Passphrase landen keine Schlüsselkopien im Backup.

### 7. Cloud-freier lokaler WLAN-Sync & Profil-Export
- Wenn du zwei eigene Geräte per QR-Code unter **Einstellungen -> Profile & WLAN-Sync** koppelst, gleicht Tapwing ausschließlich unkritische Tastatur-Einstellungen direkt im lokalen WLAN ab (`NsdManager` + privates LAN-TCP). Es gibt **keinen Cloud-Server, kein Konto und keinen Internet-Upload**; öffentliche IP-Adressen werden technisch blockiert.
- Die Übertragung ist per ECDH (P-256) und AES-256-GCM Ende-zu-Ende-verschlüsselt; Kopplungsschlüssel liegen zusätzlich im `AndroidKeyStore` geschützt und werden nicht per Auto-Backup hochgeladen.
- Sync und Profil-Exporte schließen **API-Schlüssel, Cloud-Einwilligungen, persönliche Profildaten (PII), Zwischenablage und getippte Texte** strikt aus.

### 8. Zentrale Komplettlöschung & Kontakt
Unter **Einstellungen -> Datenschutz -> Alle lokalen Daten löschen** lassen sich Profil, gelerntes Wörterbuch, Zwischenablage, Tippstatistik, API-Schlüssel, Backup-Kopien, Transparenz-Protokoll und Cloud-Freigaben zentral und unwiderruflich löschen (alternativ per Deinstallation).
Datenschutz-Kontakt: `mixxermannipropvp@gmail.com` • Online unter: `https://tapwing-keyboard.mixxermannipropvp.workers.dev/privacy`
