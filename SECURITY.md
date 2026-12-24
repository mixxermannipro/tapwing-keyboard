# Security Policy

Please report suspected vulnerabilities privately to the repository maintainer, [mixxermannipro](https://github.com/mixxermannipro). If GitHub private vulnerability reporting is enabled, use **Security → Report a vulnerability**. Otherwise request a private contact channel from the maintainer.

Include affected versions, reproduction steps, expected impact, and suggested mitigations where possible. Do not disclose credentials, personal data, or exploit details in public issues or pull requests. Please allow time for coordinated remediation before public disclosure.

Do not commit API keys, signing keys, access tokens, passwords, or private user data. Keep local configuration and signing material outside version control.

If a credential was committed, revoke or rotate it with its issuer immediately. Report the affected revision and credential type privately so the maintainer can coordinate cleanup.


## Review & build standards

- **Pull-request-only workflow:** changes land on topic branches via pull requests (never direct commits to `main`), every commit is DCO signed-off (`git commit -s`), and CI must pass before merge: unit tests, Debug/Release lint, REUSE license lint, DCO check, dependency review, CodeQL, and the unsigned-release AAB + 16 KB alignment check.
- **Supply chain:** dependency and model versions are pinned in `gradle/libs.versions.toml` / `version.properties`; downloadable models are pinned by commit, exact byte size, and SHA-256 (`LocalModelCatalog.kt`, `DownloadIntegrityVerifier`). New libraries/datasets require provenance entries (`docs/provenance.md`, `OpenSourceLicensesCatalog.kt`) in the same change.
- **Signing material stays private:** keystores, passwords, and Play service-account JSON are never committed (see `.gitignore`); release signing secrets live only in the maintainer's environment/secret store.
- **Rebuildability:** the Gradle wrapper is validated in CI and the full build is scripted (`./scripts/build-release.sh`, `./gradlew :app:assemblePlayRelease :app:bundlePlayRelease`), so anyone can rebuild a release from the same source commit with the pinned JDK 21 / SDK 37 toolchain. Gradle packaging is configured deterministically (stable entry order, fixed timestamps, pinned NDK), and every signed release APK carries a SLSA build-provenance attestation (see below).

## Verify a release download

Each signed APK on a GitHub release is published together with `SHA256SUMS.txt` and a Sigstore build-provenance attestation. Check both before installing anything downloaded from elsewhere:

```bash
sha256sum -c SHA256SUMS.txt
gh attestation verify Tapwing-v<version>-release.apk --owner mixxermannipro
```

The same two checks in one command (hash check, plus attestation with `--attest`):

```bash
./scripts/verify-reproducible-build.sh --sums SHA256SUMS.txt --attest Tapwing-v<version>-release.apk
```

The script prints `PASS`/`FAIL` per artifact and exits non-zero on any failure. `--attest` requires the GitHub CLI (`gh`) and network access to GitHub's attestation registry; the checksum check is fully offline.

## Native memory hardening (Armv9 MTE, 16 KB pages)

- Release builds set `android:memtagMode="async"` and debug/CI builds
  `android:memtagMode="sync"` in the manifests, so Armv9 Hardware Memory
  Tagging detects heap overflows / use-after-free in bundled native engines
  (Sherpa-ONNX, Llamatik, LiteRT-LM) on supported devices.
- Every 64-bit `.so` in the release AAB must have `p_align >= 16384` on all
  `PT_LOAD` segments and no executable `PT_GNU_STACK`. CI enforces this on
  every PR; locally run `scripts/check-16kb-alignment.sh` (builds the
  unsigned bundle if needed).

## Scope notes

This policy covers the Tapwing Keyboard app and its release pipeline. Bundled third-party components keep their own licenses/upstream security processes (see `docs/provenance.md`); please report upstream library vulnerabilities to the respective projects as well.
