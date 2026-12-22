# Google Play publish checklist

Package id: `com.joemobetta.accounts`
Version: 2.3.0 (versionCode 6)
AAB file: `MobettaAccounts.aab` (workflow artifact `MobettaAccounts-aab`, also on the GitHub release)
APK for sideloading: `MobettaAccounts.apk` (workflow artifact `MobettaAccounts-apk`, also on the GitHub release)
Privacy policy URL: `https://joemobetta.github.io/mobetta-accounts/privacy.html`

Do not upload anything to Play from this repo. Joseph uploads the AAB in Play
Console.

## 0. Make the upload key once, then add GitHub secrets

Run this once on your computer. Use a strong password and keep a backup of the
keystore file and passwords. Do not commit the keystore.

```bash
keytool -genkeypair -v \
  -keystore upload-keystore.jks \
  -alias mobetta-upload \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -storetype PKCS12
```

`keytool` asks for the keystore password and the key password. If you press
Enter for the key password, it uses the same password as the keystore. The
alias is `mobetta-upload`.

Make the base64 text:

```bash
# Linux
base64 -w0 upload-keystore.jks > upload-keystore.b64

# macOS
base64 < upload-keystore.jks | tr -d '\n' > upload-keystore.b64
```

On Windows PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("upload-keystore.jks")) | Set-Content upload-keystore.b64 -NoNewline
```

Add four repository secrets in GitHub: repo > Settings > Secrets and variables >
Actions > New repository secret.

| Secret name | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | The full text in `upload-keystore.b64` |
| `ANDROID_KEYSTORE_PASSWORD` | The keystore password |
| `ANDROID_KEY_ALIAS` | `mobetta-upload` |
| `ANDROID_KEY_PASSWORD` | The key password |

Keep `upload-keystore.jks` and the passwords in a safe place, such as a
password manager. Keep a second copy outside the phone.

If the secrets are missing, the Gradle build falls back to the debug key and
prints a warning. The workflow summary also says: "Upload key secrets are NOT
set. The AAB uses the debug key and is for testing only." Do not upload a
debug-signed AAB to Play.

Local build with the upload key:

```bash
export ANDROID_KEYSTORE_FILE=/path/to/upload-keystore.jks
export ANDROID_KEYSTORE_PASSWORD='...'
export ANDROID_KEY_ALIAS=mobetta-upload
export ANDROID_KEY_PASSWORD='...'
gradle --no-daemon bundleRelease
```

Local build without the secrets (debug fallback):

```bash
gradle --no-daemon bundleRelease
# Output: app/build/outputs/bundle/release/app-release.aab (debug signed)
```

## 1. Get the AAB

1. Push to `main` or run the **Build APK and AAB** workflow by hand in the
   Actions tab.
2. Wait for the green check.
3. Download the workflow artifact `MobettaAccounts-aab`. It contains
   `MobettaAccounts.aab` and `MobettaAccounts.aab.sha256`.
4. The same AAB is attached to the GitHub release `v2.3.0`.
5. Check the workflow log: it must say the upload key is set. If it shows the
   warning, fix the secrets and run it again before you upload.

## 2. Create the app in Play Console

1. Play Console > **Create app**.
2. App name: **Mobetta Accounts**.
3. Default language: English (United States).
4. App or game: **App**.
5. Free or paid: **Free**.
6. Accept the developer programme policies and the US export law declaration.
7. Package id will be `com.joemobetta.accounts` after the first AAB upload.

## 3. Enrol in Play App Signing

1. When Play Console asks about app signing, choose **Use Play App Signing**
   (recommended and required for new apps).
2. Play keeps the app signing key. Your upload key signs the AAB you upload.
3. If you later lose the upload key, request an upload key reset in Play Console
   (Setup > App signing). This is why Play App Signing matters.

## 4. Upload the AAB for internal testing first

1. Testing > Internal testing > Create new release.
2. Upload `MobettaAccounts.aab`.
3. Release notes: copy **What's new** from `play/STORE_LISTING.md`.
4. Add yourself as a tester, install from the Play link on the Samsung phone,
   and test: open the app, accept the notice, clone an app, open the clone,
   sign in. Test Help > Diagnostics too if a clone fails.
5. If it fails on the phone, do not go to production. Send the Diagnostics
   line and logcat.

## 5. App content (Policy and programmes > App content)

Complete every item:

- [ ] **Privacy policy:** paste `https://joemobetta.github.io/mobetta-accounts/privacy.html`.
- [ ] **App access:** all functionality is available without a special login.
- [ ] **Ads:** No, the app does not contain ads.
- [ ] **Content rating:** complete the questionnaire (expected Everyone or Teen; no violence, sex, gambling or user content).
- [ ] **Target audience and content:** 13+ (or 18+). Not for children.
- [ ] **Data safety:** follow `play/DATA_SAFETY.md` (no data collected, no data shared, data stays on device).
- [ ] **News app:** No.
- [ ] **COVID-19 contact tracing:** No.
- [ ] **Data deletion:** not applicable; no data collected. Note that users remove clones in the app or uninstall the app.
- [ ] **Financial features:** None.
- [ ] **Health:** None.
- [ ] **Government:** None.
- [ ] **Foreground service permission:** declare the `specialUse` service as a virtual app container. The service shows a notification.
- [ ] **`QUERY_ALL_PACKAGES` declaration:** core feature of the app. The app must list installed apps so the user can choose one to clone. The list stays on the phone and is not sent to a server.
- [ ] **`SYSTEM_ALERT_WINDOW`:** used by the container for permission and overlay screens for cloned apps.
- [ ] **Sensitive permissions:** confirm the AAB has no SMS, call log, all-files or install-packages permission. It has none.

## 6. Store listing

Copy the text from `play/STORE_LISTING.md` into **Grow > Store presence >
Main store listing**:

- [ ] App name: Mobetta Accounts
- [ ] Short description (68 characters)
- [ ] Full description (about 2200 characters)
- [ ] App icon (512 x 512 PNG)
- [ ] Feature graphic (1024 x 500 PNG)
- [ ] At least 2 phone screenshots (use the 5 ideas in `play/STORE_LISTING.md`)
- [ ] Category: Tools (or Personalisation). Choose **Tools**.
- [ ] Contact email: your developer email
- [ ] Website: `https://github.com/Joemobetta/mobetta-accounts` (optional)

## 7. Closed testing (required for new personal accounts)

If this is a **personal** developer account created **after 13 November 2023**,
Google Play requires closed testing before production:

- [ ] Testing > Closed testing > Create track.
- [ ] Add at least **12 testers** (real Google accounts) and keep them opted in
      for **14 days in a row**.
- [ ] Give testers the Play opt-in link. Ask them to install and use the app.
- [ ] After 14 days, apply for production access and answer the questions about
      your test.
- [ ] Organization accounts (and older personal accounts) do not need this step.

If you do not want to wait, keep distributing the APK from GitHub Releases as
the direct download. The APK is still built for every release.

## 8. Production

1. Production > Create new release.
2. Upload the same signed `MobettaAccounts.aab` (or a higher versionCode for a
   new build).
3. Copy the release notes from **What's new**.
4. Review the pre-launch report and any policy warnings.
5. Roll out to Production.

## 9. After publishing

- Every update needs a higher `versionCode` in `app/build.gradle`.
- Every update must be signed with the same upload key.
- The APK on GitHub Releases stays available for sideloading. The APK and AAB
  are signed with the same upload key when the secrets are set, so one can
  replace the other only if the signatures match. A debug-signed APK from a
  local test build will not install over the upload-key APK.

## 10. Licence: GPL-3.0 on Google Play

Google Play allows apps under the GNU GPL v3.0. The licence does not conflict
with Play's terms. Keep:

- `LICENSE` (GPL-3.0) in the repository.
- `THIRD_PARTY_NOTICES.md` and `THIRD_PARTY_LICENSE_Apache-2.0.txt` in the repo.
- The source link in the store listing: `https://github.com/Joemobetta/mobetta-accounts`
- The source link in the release notes and the app's Help/README.

The engine licence is still unclear (Apache-2.0 file, GPL-3.0 README sentence).
The project uses GPL-3.0 for the whole app until the engine author answers. See
`THIRD_PARTY_NOTICES.md`. Keep the source for the release tag reachable so Play
users can get the full corresponding source.

## 11. Policy check done in this repo

Checked before publishing:

- No ads, analytics, tracking or crash-reporting SDK. The engine log uploader is
  disabled.
- No in-app APK updater and no download of APKs from the internet. The engine
  only copies the APK of an app that is already installed on the phone.
- No boot receiver or background start. The container service runs while the
  app is in use and shows a foreground notification.
- The host app makes no network connections. The `INTERNET` permission is for
  cloned apps.
- High-risk permissions removed: SMS, call log, read logs, install/delete
  packages, request install packages, all-files access, background location,
  write settings and phone state.
- First-run notice added: clear text that data stays on the phone, no ads, no
  tracking, clone only apps you have the right to use, and some apps may not
  work.
- targetSdk 36 (Android 16). The engine disables the hidden-API policy at
  runtime. Native libraries are 16 KB page aligned.
- Edge-to-edge on Android 15+ is handled with system window insets on the root
  layout.
- Engine `specialUse` foreground services declare the Android 14+ subtype
  property.

Not testable in this cloud build: cloning and opening a clone on a real Android
14 phone after the targetSdk change. Test step 4 on the Samsung phone first.
