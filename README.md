# Mobetta Accounts

An ad-free app cloner for Android. It uses Android's Work profile the same way Island and Shelter do. Add a second copy of a compatible app, sign in with another account, and switch between the personal and Work copy.

No ads. No tracking. No analytics. No in-app purchases. No third-party libraries.

## Download the APK

**[Download MobettaAccounts.apk](https://github.com/Joemobetta/mobetta-accounts/releases/latest/download/MobettaAccounts.apk)**

Open that link on your Android phone. The APK is also attached to the [latest release](https://github.com/Joemobetta/mobetta-accounts/releases/latest) with a SHA-256 checksum.

- The APK is built by GitHub Actions from this repository.
- It is a release build signed with the standard Android debug key. It installs directly. It is not signed for Google Play. See [Signing](#signing) below.
- Android 7.0 or newer can install the app. Android 9.0 or newer is needed to add apps from the list. See [Limits](#limits).

## Install

1. Tap the download link on your phone.
2. If Android asks, allow your browser or Files app to install unknown apps.
3. Open the downloaded `MobettaAccounts.apk`.
4. If Play Protect shows a warning, tap **More details** and **Install anyway**.
5. Tap **Open**.

## Set up the Work profile

1. Open **Mobetta Accounts**.
2. Tap **Set up Work profile**.
3. Follow Android's own setup screens. Android creates a separate Work space and shows a Work folder or Work tab in your app drawer.
4. Return to Mobetta Accounts. The card says **Work profile is ready**.

Android allows only one Work profile on a phone. If your phone already has one from an employer or another app, Mobetta Accounts shows a clear message. Remove the old Work profile in Settings first. The app shows the steps under **How to remove the Work profile**.

## Samsung phones: if setup fails

Version 1.1.0 fixes a setup bug that made Samsung phones show **Can't set up device** and **Work Setup keeps stopping**. Older versions passed the admin receiver in the wrong format. Install the new APK over the old one and try again.

If setup still fails on a Samsung phone:

1. Restart the phone, then open Mobetta Accounts and tap **Set up Work profile** again.
2. Make sure there is no old Work profile: **Settings > Accounts and backup > Manage accounts > Work profile > Remove**. Secure Folder and Dual Messenger can also conflict with Work profile setup on some models.
3. Carrier, Knox, or company limits may block a Work profile. Contact your carrier or phone admin if the steps above do not help.

If the Work profile still cannot be set up, use Samsung's own tools for supported apps:

- [Dual Messenger](https://www.samsung.com/us/support/answer/ANS10001650): **Settings > Advanced features > Dual Messenger**. Works for some chat apps.
- [Secure Folder](https://www.samsung.com/us/support/answer/ANS10001401): **Settings > Security and privacy > More security settings > Secure Folder**. You can add apps inside it.

On Samsung phones, the app shows **Samsung phone? Setup help** with these steps and links to Samsung's support pages.

## Clone an app

1. In Mobetta Accounts, find the app in the list.
2. Turn on its switch. The app opens the Work side and asks Android to install the same app there.
3. If Android shows a confirmation screen, tap **Install**. If Android says app installs are blocked, tap **Open app install settings**, turn on **Allow from this source**, then go back to Mobetta Accounts and try again.
4. The Work side says **Added to Work**. Tap **Done** to go back.
5. In the app list, tap **Work** to open the Work copy. Sign in with your second account, just as you would on a new phone.
6. Tap **Personal** to open your original copy with your original login.

The Work copy has its own data and its own login. Your personal copy is not changed.

To remove an app from the Work profile, turn its switch off and confirm. This removes the Work copy and its Work data. The personal copy stays.

## Remove the Work profile

Removing the Work profile deletes every app and all data in the Work profile, including second accounts. Your personal apps and data are not affected.

1. Open your phone's **Settings**.
2. Tap **Accounts** (or **Passwords and accounts**) or **Work profile**.
3. Tap **Work profile**, then **Remove work profile**.
4. Confirm.

You can also tap **How to remove the Work profile** inside Mobetta Accounts to see these steps and open Settings.

## Limits

- **One extra copy per app.** Android's public Work profile APIs allow one Work profile, so each app can run in two places: personal and Work. That gives two accounts for an app, not unlimited accounts. Mobetta Accounts does not use root, hidden APIs, or security bypasses.
- **Some apps will not work in a Work profile.** Banking apps, some messengers, payment apps, DRM apps, and apps that block cloning or require a single device account may install but refuse to run or sign in. That is the app's own choice. Mobetta Accounts cannot and will not bypass it.
- **Some pre-installed system apps cannot be removed** from the Work profile, or may fail to copy.
- **Android 9 or newer is needed to add apps from the list.** On Android 7 and 8 the app can install and set up a Work profile, but Android does not provide the cross-profile APIs needed to copy an app into Work. You can still use Play Store inside Work to install apps there.
- **Play Store and other stores can be cloned** like other apps. Updates from a store may change the app in one or both copies.
- **If an install is blocked**, open Work profile settings on your phone and allow app installs for Mobetta Accounts (Work). Some phone makers block sideloading in a Work profile; Mobetta Accounts cannot override that.
- **Not a tool for abuse.** It has no features for bypassing bans, faking views, or running apps that block cloning.

## Privacy and permissions

- No ads, tracking, analytics, telemetry, or purchases. No third-party libraries.
- No internet servers are contacted. The app has the `INTERNET` permission only to copy an app's APK files over a private loopback connection inside your phone, from the personal copy to the Work copy. The connection is authenticated with the app's signing key. Nothing leaves the phone.
- The app lists installed apps that have a launch icon so it can show the list. It does not read other apps' data or accounts.
- `REQUEST_DELETE_PACKAGES` lets the Work copy ask Android to remove an app from the Work profile. Android shows its own confirmation screen.
- `BIND_DEVICE_ADMIN` is required so Android can make Mobetta Accounts the profile owner of the Work profile it creates. The app sets only the Work profile name and enables the profile. It does not set passwords, wipe devices, or restrict apps.
- App data is not backed up. No account credentials are stored.

## Build from source

Requirements: Java 17, Gradle 8.9, Android SDK platform 34, build-tools 34.0.0.

```bash
export ANDROID_HOME=/path/to/android-sdk
gradle lintRelease assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

The APK is built automatically by [GitHub Actions](.github/workflows/build.yml) on each push to `main`. A push to `main` uploads the APK to the release that matches `versionName` in `app/build.gradle` (currently `v1.1.0`). A tag such as `v1.1.1` creates that release. You can also run the workflow by hand from the Actions tab.

## Signing

The release APK is signed with the standard Android debug key so it can be installed without any setup. This is fine for direct downloads, testing, and personal use. It is not suitable for Google Play.

Before publishing to Google Play, or if you want app updates to install over an older copy without uninstalling it first, create a private release keystore and sign the APK with it. Keep the keystore and passwords out of the repository. Add them as GitHub Actions secrets and update `app/build.gradle` to use them.

## Package

- App name: **Mobetta Accounts**
- Version: 1.1.0
- Package: `com.joemobetta.accounts`
- Target SDK: 34 (Android 14)
- Minimum SDK: 24 (Android 7.0)
