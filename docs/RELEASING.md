# Releasing AndroKern

Status: v0.1.0 is prepared but not yet published (signing key and secrets are set up). Release signing certificate SHA-256 (public):
`6F:22:E1:EC:3A:74:29:F9:95:C0:25:3F:0B:94:8D:80:DC:7B:E2:4D:0E:33:FA:DA:00:65:B6:86:CD:85:B1:D7`. The applicationId
`dev.androkern` is now permanent. Nothing in this repository contains a key, and `.github/workflows/release.yml` is the only workflow that runs automatically, and only when a version tag is
pushed (or started by hand): it runs all checks, builds the signed APK and publishes it. Nothing runs on pushes to `main` or pull requests,
so run `scripts/ci.sh all` locally first. `.github/workflows/mesa.yml` (manual) builds the GPU package.

## Placeholders the owner must settle before the first public release

- **applicationId** (`app/build.gradle.kts`, currently the development id `dev.androkern`). It can never change afterwards: Android
  treats another id as another app and an update path would not exist.
- **Signing key.** One permanent release key. Debug builds are signed with a throwaway debug key and can never be updated to a
  release build (Android refuses a different signer); testers uninstall first.
- **Repository.** The updater reads `owner/repo` from `-Pandrokern.updateRepo=owner/repo` (the release workflow passes
  `github.repository`). A local build without it has no update source and shows "not configured".

## Version scheme

- `versionName`: `MAJOR.MINOR.PATCH`, optionally `-beta.N` for the beta channel.
- `versionCode` (integer, **only ever increases**): `MAJOR * 10000 + MINOR * 100 + PATCH` (1.2.3 is 10203), bumped by hand in
  `app/build.gradle.kts` together with `versionName` and `BuildInfo.kt`. The updater compares codes only, never names. The current
  development value is `1` / `0.1.0`; the scheme starts at the first public tag.
- A beta gets its own code like any release (a `1.3.0-beta.1` takes the next free code and the final `1.3.0` a higher one). Never
  reuse a code and never publish a lower code than any earlier release, stable or beta: a user on beta code N is never offered a
  stable with a code below N ("downgrade") and stable-channel users never see pre-releases.
- Tags: `vX.Y.Z` (stable) and `vX.Y.Z-beta.N` (published as a GitHub pre-release). The workflow refuses a tag that does not match
  `versionName`.

## Changelog

`CHANGELOG.md`, newest first, one `## [X.Y.Z] - date` section per release. The section of the tag becomes the release notes and
the `changelog` field of the manifest. A release without a section fails the workflow. Optional `<!-- min-from: N -->` inside the
section sets `minFromVersionCode` (default 1): the lowest installed version code allowed to update straight to this release. Set
it when a data migration cannot jump that far; users older than N see "install the intermediate release first" and must go through
a release that has `min-from` low enough (keep such intermediate releases available).

## Release assets

Created by the workflow for every tag:

| asset | content |
| --- | --- |
| `androkern-X.Y.Z.apk` | signed `github` flavor release APK |
| `androkern-X.Y.Z.apk.sha256` | `sha256sum` line, for people |
| `androkern-update.json` | manifest read by the updater |

Manifest (`schema` 1):

```json
{ "schema": 1, "applicationId": "...", "versionName": "1.2.0", "versionCode": 10200, "minFromVersionCode": 1,
  "channel": "stable", "changelog": "...", "apk": { "name": "androkern-1.2.0.apk", "sha256": "<hex>", "size": 123 },
  "certSha256": "<signing certificate SHA-256, hex>" }
```

The updater trusts the manifest only for hash, size and the version policy. The signer it requires is the **installed app's**
own signer; the manifest's `certSha256` must equal it, and so must the downloaded APK's signer, before Android is asked to install.

## Procedure (once the owner is ready)

1. Update `CHANGELOG.md`, bump `versionCode` and `versionName` (and `BuildInfo.kt`), merge to `main`, and run `scripts/ci.sh all` locally (nothing runs on `main`).
2. `git tag vX.Y.Z && git push origin vX.Y.Z` (the owner does this; nothing here does).
3. Watch the Release workflow. It fails early and clearly when a signing secret is missing or the tag and version disagree.
4. Install the published APK over the previous release on a real device and check the update path (docs/PHASE7B-UPDATE.md).

Required repository secrets: `ANDROKERN_KEYSTORE_B64` (`base64 -w0 release.keystore`), `ANDROKERN_KEYSTORE_PASSWORD`,
`ANDROKERN_KEY_ALIAS`, `ANDROKERN_KEY_PASSWORD`.

## Signing key backup checklist

- [ ] Key generated on a trusted machine, offline, with a strong passphrase (key size 4096 RSA or EC P-384; validity 30+ years).
- [ ] Keystore plus passphrase stored in at least two independent places (password manager and an encrypted offline copy in a different location).
- [ ] The recovery of the backup was tested: restore it on another machine and run `apksigner sign` on a scratch APK.
- [ ] The certificate SHA-256 fingerprint is written down in the repository docs (public information) so anyone can compare it.
- [ ] GitHub secrets set; no copy of the keystore in the repository, in CI logs, or in artifacts.
- [ ] Decide who else may recover the key if the owner cannot.
- [ ] Never regenerate the key: a lost key means every user must uninstall (losing their data) to get another signer.

## F-Droid

The `fdroid` flavor has no updater and no `REQUEST_INSTALL_PACKAGES`. Verify F-Droid's current inclusion rules, signing model
(F-Droid signs its own builds unless reproducible-build verification is set up) and anti-features before submitting.

## Developer commands

- `./gradlew :app:installDebug` installs the github debug build (alias of `:app:installGithubDebug`); `installFdroidDebug` for the other flavor.
- `./gradlew :app:assembleDebug` builds both flavors; APKs are under `app/build/outputs/apk/<flavor>/debug/`.
- `:app:testDebugUnitTest` and `:app:lintDebug` run for both flavors.
