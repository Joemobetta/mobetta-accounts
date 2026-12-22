# Third-party notices

Mobetta Accounts uses open-source software. The host UI in `app/` is original code for this project.

## License of Mobetta Accounts

Mobetta Accounts as a whole is distributed under the **GNU General Public License, version 3.0** (`LICENSE`). This is the stricter reading of the container engine license, described below. It also meets the Apache-2.0 terms of the engine (attribution, license copy, statement of changes). If the engine author confirms that Apache-2.0 applies and the engine contains no GPL-3.0 code, the project can later switch to a more permissive license.

## BlackBox Reborn (virtual container engine)

- Source: https://github.com/fdavids77/BlackBoxReborn
- Pinned commit: `7b86a9d62a974650e0659825758931cd91140827`
- Used modules: `Bcore`, `black-reflection`, `compiler`
- How it is used: fetched by `scripts/fetch_engine.sh` and patched by `scripts/prepare_engine.py`.

### Conflicting license statements in BlackBox Reborn

Checked on 2026-12-21 at the pinned commit and on `main`:

- The repository `LICENSE` file is the **Apache License 2.0**. It was added in the first commit and has not changed. GitHub shows the repository license as Apache-2.0.
- The repository `README.md` license section says **"GPL-3.0 — same as upstream BlackBox"**, and its license badge links to the `LICENSE` file.
- The README claim about upstream is not correct. `FBlackBox/BlackBox` (original BlackBox, named in the credits) uses Apache-2.0 in its `LICENSE` file and README. The NewBlackBox baseline named in the fork history (`ALEX5402/NewBlackbox`) also uses Apache-2.0. An earlier NewBlackbox README (ECHO403) credits VirtualApp and marks VirtualApp as GPL-3.0, while licensing itself Apache-2.0.
- The repository has no `NOTICE` file. Source files in the used modules have no project-wide GPL or Apache header. The AIDL files are Android Open Source Project files under Apache-2.0.

Result: Apache-2.0 is the declared license file, and the GPL-3.0 sentence is not supported by any repository file. The license is not fully clear until the author answers two questions:

1. Which license applies to the repository: Apache-2.0 or GPL-3.0?
2. Does the engine include code copied from VirtualApp (GPL-3.0)?

Until the author answers, Mobetta Accounts follows the stricter reading and meets both licenses.

### How Mobetta Accounts meets both licenses now

- The whole app is distributed under GPL-3.0 (`LICENSE`).
- The Apache-2.0 license text is kept in `THIRD_PARTY_LICENSE_Apache-2.0.txt`.
- Attribution to BlackBox Reborn and its upstream projects is kept in this file and in `README.md`.
- The changes to the engine files are listed below and are applied by `scripts/prepare_engine.py`. This is the notice of changed files that Apache-2.0 asks for.
- The source for a release is this repository at the release tag, plus the engine source at the pinned commit above. `scripts/fetch_engine.sh` downloads that exact commit.

### What the owner must do next

1. Open an issue at https://github.com/fdavids77/BlackBoxReborn/issues and ask the two questions above. Keep the answer. Do this before wider distribution.
2. If the author confirms **Apache-2.0** and no VirtualApp code: keep the attribution, the Apache-2.0 text and the notice of changes. You may then change the app license to Apache-2.0 or another permissive license.
3. If the author confirms **GPL-3.0** or VirtualApp-derived code: keep the app under GPL-3.0. Add a VirtualApp credit and the GPL-3.0 notice. Attach the engine source (or a full source archive) to each release, or make sure the pinned source stays reachable, so users get the complete source with the APK. Do not add license terms that limit redistribution.
4. If the author does not answer and you do not accept the GPL-3.0 terms: stop distributing this engine and switch to an engine with one clear license.

Changes made by Mobetta Accounts to the engine:

1. `LogSender` no longer contains network code. `BlackBoxCore.sendLogs` does nothing. No crash logs or device data are uploaded.
2. The WhatsApp Play Integrity bridge experiment is disabled.
3. The engine manifest no longer sets `usesCleartextTraffic`.
4. Duplicate and non-Android permissions were removed from the engine manifest. The camera hardware feature is optional.
5. Split APK support: `InstallOption`, `BlackBoxCore`, `CopyExecutor`, `BPackage`, `PackageManagerCompat` and `BActivityThread` carry and use split APK paths.
6. Android 14+ launch fix: `BPackage` and `BPackageManagerService` copy components and launcher filters from `PackageInfo` and repair saved clones at service start.
7. Google Play preparation: the engine manifest keeps only permissions that clone apps need (no SMS, call log, install-package, all-files or log access), and the `specialUse` foreground services declare the Android 14+ subtype property.

The engine also bundles or depends on:

- **Dobby** (Apache-2.0): prebuilt static native libraries in `Bcore/src/main/cpp/Dobby`.
- **xdl** (Apache-2.0): source in `Bcore/src/main/cpp/xdl`.
- **FreeReflection** by tiann (Apache-2.0): Maven dependency `com.github.tiann:FreeReflection`.
- **toml4j** (MIT): Maven dependency `com.moandjiezana.toml:toml4j`.
- **AndroidX AppCompat / Material Components** (Apache-2.0): Maven dependencies of the engine.

Mobetta Accounts does not use the BlackBox Reborn sample app, its ads or VIP features, its location spoofing UI, or its Xposed module features.
