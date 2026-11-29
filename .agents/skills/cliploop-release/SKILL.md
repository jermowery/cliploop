---
name: cliploop-release
description: >-
  Runbook for preparing, verifying, tagging, and publishing ClipLoop releases
  to GitHub Releases and Google Play. Use when bumping versions, updating
  changelogs, syncing store listing graphics, or troubleshooting release.yml.
---

# ClipLoop Release Runbook

Use this workflow when cutting a new release (`vX.Y.Z`) of ClipLoop (`dev.mowery.cliploop`).

## 1. Pre-Release Checks

1. Verify dependency license attributions match shipped dependencies:
   ```bash
   ./gradlew :app:dependencies --configuration releaseRuntimeClasspath --no-daemon
   ```
   If any new runtime library was added, update `OpenSourceCatalog` in
   [OpenSourceLicense.kt](../../../app/src/main/kotlin/dev/mowery/cliploop/model/OpenSourceLicense.kt)
   and [THIRD_PARTY_LICENSES.md](../../../THIRD_PARTY_LICENSES.md), and add any
   new verbatim license text to `app/src/main/res/raw/`.

2. Update release notes (version code formula in `.github/workflows/release.yml`
   is `MAJOR*10000 + MINOR*100 + PATCH`):
   - `distribution/whatsnew/whatsnew-en-US` (used by `r0adkll/upload-google-play`)
   - `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`

3. Run full local verification:
   ```bash
   ./scripts/verify.sh
   ```

## 2. Commit & Push via Jujutsu (`jj`)

Always use `jj --no-pager` (never `git` directly for mutations):

```bash
jj --no-pager commit -m "Release vX.Y.Z"
jj --no-pager bookmark set main -r @-
jj --no-pager git push --bookmark main
```

## 3. Trigger Automated Release

- **Preferred (Git tag):**
  ```bash
  git tag vX.Y.Z && git push origin vX.Y.Z
  ```
  `.github/workflows/release.yml` automatically:
  1. Runs `testDebugUnitTest` and `lintDebug`.
  2. Signs `cliploop-X.Y.Z.apk` and `cliploop-X.Y.Z.aab` using GitHub Secrets (`KEYSTORE_BASE64`, `KEY_ALIAS`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`).
  3. Creates a GitHub Release with `SHA256SUMS.txt` and `mapping.txt`.
  4. Uploads the `.aab`, `mapping.txt`, and `distribution/whatsnew` to Google Play via `PLAY_SERVICE_ACCOUNT_JSON`.
  5. Runs `python3 scripts/sync-play-listing.py` to sync `en-US` title, descriptions, `icon.png`, `featureGraphic.png`, and `phoneScreenshots`.

- **Manual dispatch (for choosing `track` or `draft` status):**
  ```bash
  gh workflow run release.yml -R jermowery/cliploop -f version=X.Y.Z -f track=production -f status=completed
  ```
