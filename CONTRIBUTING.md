# Contributing to Tapwing

Open an issue for substantial proposals. Submit focused pull requests and
describe the change, what you tested and the origin of any third-party code
or assets. Before submitting code, run:

```sh
./scripts/check-docs-version.sh
./scripts/check-spdx-headers.sh
reuse lint
./gradlew :app:testPlayDebugUnitTest :app:assemblePlayDebug :app:assembleFossDebug
git diff --check
```

## Documentation & version sync

Version badges, the “Letzte Änderungen” block, Play Store docs and website
metadata are generated. Do not edit them by hand. Update the source instead:

- `version.properties` for `versionName` / `versionCode`
- `PRIVACY_POLICY.md` for the effective date
- `CHANGELOG.md` for release notes

Then run:

```sh
./scripts/sync-docs-version.sh
./scripts/check-docs-version.sh
```

The `Sync Docs & Version` workflow keeps `main` up to date automatically.
The `Deploy Website` workflow publishes `site/` to Cloudflare Workers after
changes on `main` (see [docs/website-deploy.md](docs/website-deploy.md)).

## Licensing & Developer Certificate of Origin (DCO)

Tapwing is licensed under the **GNU General Public License v3.0 or later**
(`GPL-3.0-or-later`; see [LICENSE](LICENSE) and [LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md)).
All contributions are accepted under `GPL-3.0-or-later` (including the Section 7
additional permission in [LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md)).

Every commit must include a `Signed-off-by` line certifying the
[Developer Certificate of Origin (DCO)](https://developercertificate.org/):

```text
Signed-off-by: Your Name <you@example.com>
```

You can add this automatically with `git commit -s`. By adding `Signed-off-by`,
you certify that you wrote the contribution or otherwise have the right to
submit it under `GPL-3.0-or-later`. Identify any separately licensed portions
and their notices in the pull request. Tick the DCO checkbox in the pull
request template; CI marks pull-request commits without a `Signed-off-by`
line (bots and the repository owner are exempt).

See [TRADEMARKS.md](TRADEMARKS.md) for trademark and branding rules.
Keep keys, signing files and personal data out of commits and screenshots.
Use the [private reporting process](SECURITY.md) for vulnerabilities.
