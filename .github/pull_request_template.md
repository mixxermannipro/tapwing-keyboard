## Was

Kurz: was ändert sich?

## Warum

Welches Problem löst das?

## Wie geprüft

- [ ] `./scripts/check-docs-version.sh`
- [ ] `./scripts/check-spdx-headers.sh`
- [ ] `reuse lint`
- [ ] `./gradlew :app:assemblePlayDebug :app:assembleFossDebug :app:testPlayDebugUnitTest :app:testFossDebugUnitTest :app:lintPlayDebug :app:lintFossDebug`
- [ ] `git diff --check`
- [ ] manuell angesehen

## Developer Certificate of Origin (DCO)

- [ ] I certify the [Developer Certificate of Origin (DCO)](https://developercertificate.org/): every commit in this pull request carries a `Signed-off-by` line (`git commit -s`), and I have the right to submit these changes under `GPL-3.0-or-later` (including the Section 7 additional permission in [LICENSE-EXCEPTION.md](../LICENSE-EXCEPTION.md)).

## Risiko und Rücknahme

Was kann schiefgehen? Wie macht man es rückgängig?

## Verweise

Closes #
