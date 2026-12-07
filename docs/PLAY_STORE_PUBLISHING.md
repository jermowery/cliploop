# Google Play Store Publishing Guide (One-Time Setup + Automated Releases)

ClipLoop is engineered so that after a single one-time Google Play Console setup, **every release is 100% automated from GitHub tags (`v1.0.0`, `v1.0.1`, ...)**.

## 1. One-Time Keystore & GitHub Secrets Setup

Generate an upload keystore locally (never commit it):

```bash
./scripts/generate-keystore.sh cliploop-upload.jks cliploop
```

Save the keystore in a safe offline backup (e.g., password manager), then configure GitHub Actions secrets:

```bash
base64 -w0 cliploop-upload.jks | gh secret set KEYSTORE_BASE64 -R jermowery/cliploop
gh secret set KEY_ALIAS -b"cliploop" -R jermowery/cliploop
gh secret set KEYSTORE_PASSWORD -R jermowery/cliploop
gh secret set KEY_PASSWORD -R jermowery/cliploop
```

Build the first signed `.aab` locally:

```bash
KEYSTORE_PATH="$PWD/cliploop-upload.jks" \
KEY_ALIAS="cliploop" \
KEYSTORE_PASSWORD="..." \
KEY_PASSWORD="..." \
./gradlew bundleRelease
```

The signed bundle is at `app/build/outputs/bundle/release/app-release.aab`.

## 2. One-Time Google Play Console Setup

Google Play requires creating the app shell and uploading the first `.aab` manually once before API-based uploads work:

1. Open [Google Play Console](https://play.google.com/console) -> **Create app**:
   - **App name:** `ClipLoop`
   - **Default language:** English (United States)
   - **App or game:** App
   - **Free or paid:** Free
2. Enroll in **Play App Signing** (recommended default when uploading the first `.aab`).
3. Upload `app-release.aab` once to **Internal testing** (or **Closed testing** if you need the 12-tester / 14-day rule for a personal account created on or after Nov 13, 2023).
4. Complete the Play Console Policy Declarations:
   - **Privacy Policy URL:** `https://mowery.dev/cliploop/privacy-policy.html`
   - **App Access:** All functionality is available without special access / login.
   - **Ads:** No, my app does not contain ads.
   - **Content Rating (IARC):** Utility / Productivity -> All Ages (no violence, no user-generated sharing network, no location).
   - **Target Audience:** General public (e.g., 13+ or All Ages — no child-directed appeal needed).
   - **Data Safety:**
     - Does your app collect or share any of the required user data types? **No.**
     - (ClipLoop has zero `INTERNET` permission, zero analytics, and processes everything locally.)
   - **Foreground Service Permissions (App Content):**
     - Declare `mediaProcessing` (Android 15+ local video-to-GIF/WebP/WebM conversion so switching apps does not freeze or kill active encoding) and `dataSync` (Android 14 compatibility fallback for the same local conversion foreground service).
   - **Store Listing Graphics:** Ready in `fastlane/metadata/android/en-US/images/`:
     - App icon (`512x512`): `icon.png`
     - Feature graphic (`1024x500`): `featureGraphic.png`
     - Title / Short / Full descriptions in `fastlane/metadata/android/en-US/*.txt`.
     - Add 2+ phone screenshots captured from an Android device or emulator (`android screen capture`).

## 3. Connect Automated Play Publishing via Service Account

To let `.github/workflows/release.yml` automatically upload future `.aab` builds + store metadata + changelogs to Google Play:

1. In [Google Cloud Console](https://console.cloud.google.com/), create a project (or reuse one) and enable the **Google Play Android Developer API**.
2. Create a **Service Account** (e.g., `cliploop-play-publisher`) and generate a JSON key (`play-service-account.json`).
3. In **Google Play Console -> Users and permissions -> Invite new users**, add the service account's email (`...@...iam.gserviceaccount.com`) with **App permissions** for **ClipLoop**:
   - View app information and download bulk reports
   - Manage testing tracks and edit drafts
   - Release apps to testing tracks (and Release to production, if you want CI to promote to production)
4. Store the JSON key in GitHub Secrets and delete the local file if not needed:
   ```bash
   gh secret set PLAY_SERVICE_ACCOUNT_JSON -R jermowery/cliploop < play-service-account.json
   ```

## 4. Automated Releases Going Forward

From then on, releasing a new version requires only tagging and pushing:

```bash
git tag v1.0.1
git push origin v1.0.1
```

GitHub Actions (`release.yml`) automatically:
1. Runs all unit tests and Android lint.
2. Computes `versionName = 1.0.1` and `versionCode = 10001` (`MAJOR*10000 + MINOR*100 + PATCH`).
3. Builds & signs the release `.apk` and `.aab` with ProGuard/R8 mapping and native debug symbols zip.
4. Publishes a GitHub Release with SHA-256 checksums.
5. Uploads the `.aab`, `mapping.txt`, native debug symbols (embedded or `native-debug-symbols.zip`), and `fastlane/metadata/android` to Google Play (`production` track by default, or select `internal` / `alpha` / `beta` via **Actions -> Release -> Run workflow**).

## 5. Digital Asset Links (Android App Links & PWA Association)

Because ClipLoop's web app lives under `https://mowery.dev/cliploop/app/` while the Digital Asset Links file must live at the **domain root**, publish the following JSON at `https://mowery.dev/.well-known/assetlinks.json` (in the root `mowery.dev` site repository, with `Content-Type: application/json`):

```json
[
  {
    "relation": ["delegate_permission/common.handle_all_urls"],
    "target": {
      "namespace": "android_app",
      "package_name": "dev.mowery.cliploop",
      "sha256_cert_fingerprints": [
        "<PLAY_APP_SIGNING_SHA256_FINGERPRINT>"
      ]
    }
  }
]
```

Replace `<PLAY_APP_SIGNING_SHA256_FINGERPRINT>` with the uppercase colon-separated SHA-256 certificate fingerprint from **Google Play Console -> Release -> Setup -> App signing** (not the upload key). You can verify the live file and domain verification status with:

```bash
curl -sS https://mowery.dev/.well-known/assetlinks.json
```

Once published alongside an Android release containing `asset_statements` and `android:autoVerify="true"`, confirm the domain link shows verified under **Google Play Console -> Grow -> Deep links**.
