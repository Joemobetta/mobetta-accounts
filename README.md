# Mobetta Accounts

A free app cloner for Android. Clones run **inside the app's own virtual space**, like Multiple Accounts: Dual Space. **No work profile is needed.**

Add a second copy of an app, open it inside Mobetta Accounts, and sign in with another account.

No ads. No tracking. No analytics. No in-app purchases. No account.

## Download the APK

**[Download MobettaAccounts.apk](https://github.com/Joemobetta/mobetta-accounts/releases/latest/download/MobettaAccounts.apk)**

Open that link on your Android phone. The APK is also attached to the [latest release](https://github.com/Joemobetta/mobetta-accounts/releases/latest) with a SHA-256 checksum.

- Version 2.3.0 prepares Google Play: targetSdk 36 (Android 16), a Play AAB, fixed upload-key signing, fewer permissions, and a first-run notice.
- The APK and AAB are built by GitHub Actions from this repository.
- The APK is for direct install (sideloading). When the upload-key secrets are set, it is signed with the upload key. When they are missing, it uses the debug key and the build warns.
- The AAB (`MobettaAccounts.aab`) is for Google Play. Upload it only when the build log says the upload key is set.
- If you have an old debug-signed copy installed, uninstall it first. A build signed with a different key cannot install over it.
- Android 7.0 or newer. The container ships ARM native libraries (arm64-v8a and armeabi-v7a).

## Install

1. Tap the download link on your phone.
2. If Samsung Auto Blocker or Android blocks the install, allow installs from your browser or Files app for this one file. See [Samsung phones](#samsung-phones).
3. Open the downloaded `MobettaAccounts.apk`.
4. If Play Protect shows a warning, tap **More details** and **Install anyway**.
5. Tap **Open**. Allow notifications when Android asks, so clones can show notifications.

## Use

1. Open **Mobetta Accounts**. The **My Clones** tab is empty at first.
2. Read the first-run notice, then tap **I understand**.
3. Tap **Installed Apps**.
4. Find an app and tap it (or tap **Clone**). Wait for the message "Cloned ...".
5. Tap **My Clones**, then tap the clone to open it.
6. Sign in inside the clone with your second account, as you would on a new phone.
7. Tap **Rename** on a clone to give it a clear name. Tap **Remove** to delete the clone and its data. The original app is not changed.
8. Tap **Help** in the header for the short list of what works and what does not.

Clones keep their own data and login. Data stays inside Mobetta Accounts. There is one clone per app.

## What can be cloned, and what cannot

The clone runs inside a virtual container. The app is not installed a second time by Android. This is the same basic method that Multiple Accounts: Dual Space, Parallel Space and similar apps use.

**Usually works:**
- Most social, messaging and shopping apps: WhatsApp (new login or existing session), Facebook, Instagram, Messenger, TikTok, Snapchat, Telegram, shopping apps and many games.
- Apps that do not check the device or the container.

**Often fails or is blocked:**
- **Banking, payment, wallet and government ID apps.** They use Google Play Integrity, hardware-backed checks or their own tamper checks. Many refuse to run in a virtual container. Mobetta Accounts does not and cannot bypass these checks. Do not put banking apps in a clone.
- **Google apps and Google sign-in.** Clones do not get full Google Play Services, so Chrome, Gmail, YouTube, Google Drive and "Sign in with Google" may fail or crash.
- **WhatsApp account linking by QR code.** New logins and existing sessions can work. The companion link handshake can fail because the container has a different Android user ID.
- **Apps that block virtual spaces, root, emulators or screen capture** (secure-screen apps, some games with anti-cheat, some password managers).
- **Pre-installed system apps** that were never updated. These are hidden from the list.
- **Apps that need Google Play Billing** for purchases.

## Limits from Google Play and Samsung

- **Google Play policy:** Google Play restricts `QUERY_ALL_PACKAGES`, the permission that lets an app list other installed apps. Play requires a declaration and may reject or remove app cloners. The declaration text is in `play/DATA_SAFETY.md`. Repackaging another app's APK or bypassing its terms can also break Play policy and the app's terms of service. Mobetta Accounts has no ban-bypass or anti-cheat features. The direct APK download stays available.
- **Samsung Auto Blocker:** On One UI 6 (Android 14) and newer, Auto Blocker is on by default and blocks APK installs from browsers and file managers, not only app cloners. To install this APK, go to **Settings > Security and privacy > Auto Blocker** and turn it off for the install, then turn it back on.
- **Samsung Secure Folder, Knox and Dual Messenger:** These use Samsung's own container system. Secure Folder and Knox can limit what other containers can do. Some apps may detect a virtual space or refuse to run. If a clone crashes, remove it and try another app. Samsung's built-in tools are a good fallback for apps that need Knox:
  - [Dual Messenger](https://www.samsung.com/us/support/answer/ANS10001650): **Settings > Advanced features > Dual Messenger**. Works for supported chat apps.
  - [Secure Folder](https://www.samsung.com/us/support/answer/ANS10001401): **Settings > Security and privacy > More security settings > Secure Folder**. You can add many apps inside it.
- **Not a security boundary.** Clones are separated by app data, not by a separate lock or encryption key. Anyone who can unlock your phone may open Mobetta Accounts. Do not treat a clone as safer than the real app.

## Privacy and permissions

- No ads, tracking, analytics, telemetry, log upload or purchases.
- No Mobetta Accounts server is contacted. The app makes no network connections of its own. Cloned apps use the phone's network as normal, under the `INTERNET` permission.
- The container engine from BlackBox Reborn had a crash-log uploader. This project removes it and disables log sending. The build applies that patch with `scripts/prepare_engine.py`.
- The APK declares the Android permissions that cloned apps may ask for (camera, microphone, location, storage, contacts, notifications and so on). The host UI does not use them. Android grants dangerous permissions only if you grant them; cloned apps that need them may not work without a grant.
- High-risk permissions are not declared: no SMS, call log, read logs, install/delete packages, request install packages, all-files access, background location, write settings or phone state.
- `QUERY_ALL_PACKAGES` is used only to show the list of installed apps you can clone.
- App data is not backed up. No account credentials are stored by Mobetta Accounts.
- Privacy policy: https://joemobetta.github.io/mobetta-accounts/privacy.html

## Build from source

Requirements: Java 17, Gradle 8.14.5, Android SDK platform 36, build-tools 36.1.0, NDK 27.0.12077973, and `git`.

```bash
export ANDROID_HOME=/path/to/android-sdk
bash scripts/fetch_engine.sh      # fetch pinned BlackBox Reborn engine + apply patches
gradle --no-daemon assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

`Bcore/`, `black-reflection/` and `compiler/` are fetched from [BlackBox Reborn](https://github.com/fdavids77/BlackBoxReborn) at commit `7b86a9d62a974650e0659825758931cd91140827` and patched. They are not stored in this repository. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

The APK and AAB are built automatically by [GitHub Actions](.github/workflows/build.yml) on each push to `main`. A push to `main` uploads them to the release that matches `versionName` in `app/build.gradle` (currently `v2.3.0`). You can also run the workflow by hand from the Actions tab.

For the Play bundle locally:

```bash
gradle --no-daemon bundleRelease
# AAB: app/build/outputs/bundle/release/app-release.aab
```

## License

Mobetta Accounts is free software under the **GNU GPL v3.0** (`LICENSE`). Source is in this repository at each release tag.

The container engine (BlackBox Reborn) has conflicting license statements. Its repository `LICENSE` file is Apache-2.0, but its README says GPL-3.0 "same as upstream BlackBox". The original BlackBox project uses Apache-2.0. The engine's author has not answered yet. Until that is clear, this project uses the stricter reading: GPL-3.0 for the whole app, with Apache-2.0 notices and the list of engine changes kept. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the facts, the verification date, and the steps the owner must take.

## Google Play

Play store files are in [`play/`](play/):

- [Store listing text](play/STORE_LISTING.md)
- [Privacy policy](play/PRIVACY.md) and public page at https://joemobetta.github.io/mobetta-accounts/privacy.html
- [Data safety answers](play/DATA_SAFETY.md)
- [Play Console checklist and upload-key steps](play/CHECKLIST.md)

Each GitHub Actions run builds the sideload APK (`MobettaAccounts.apk`) and the Play bundle (`MobettaAccounts.aab`). Both are workflow artifacts and are attached to the release. The AAB is signed with the Play upload key when the upload-key secrets are set.

## Signing

`app/build.gradle` reads the Play upload key from these environment variables (GitHub Actions secrets in CI):

- `ANDROID_KEYSTORE_BASE64` (base64 of the keystore file) or `ANDROID_KEYSTORE_FILE` (a path)
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

If they are missing, the build falls back to the debug key and prints a warning. The debug key is different on each CI runner. Use the upload key for Play and for stable sideload updates. Never commit the keystore. Exact `keytool` commands are in [play/CHECKLIST.md](play/CHECKLIST.md).

Use Play App Signing in Play Console. Your upload key signs the AAB; Google holds the app signing key.

## Package

- App name: **Mobetta Accounts**
- Version: 2.3.0 (versionCode 6)
- Package: `com.joemobetta.accounts`
- Compile SDK: 36 (Android 16)
- Target SDK: 36 (Android 16). The container engine disables the hidden-API policy at runtime.
- Minimum SDK: 24 (Android 7.0)
- Native ABIs: arm64-v8a, armeabi-v7a
- License: GNU GPL v3.0 (`LICENSE`)
