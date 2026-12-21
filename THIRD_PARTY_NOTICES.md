# Third-party notices

Mobetta Accounts uses open-source software. The host UI in `app/` is original code for this project.

## BlackBox Reborn (virtual container engine)

- Source: https://github.com/fdavids77/BlackBoxReborn
- Pinned commit: `7b86a9d62a974650e0659825758931cd91140827`
- License: Apache License 2.0 (license text in `THIRD_PARTY_LICENSE_Apache-2.0.txt`)
- Used modules: `Bcore`, `black-reflection`, `compiler`
- How it is used: fetched by `scripts/fetch_engine.sh` and patched by `scripts/prepare_engine.py`.

BlackBox Reborn is a fork of NewBlackBox, which is based on BlackBox and VirtualApp. The upstream README also mentions GPL-3.0 in its credits, but the repository `LICENSE` file and GitHub license detection are Apache-2.0. This project relies on that Apache-2.0 license file. If the upstream author clarifies a different license, that should be checked before redistribution.

Changes made by Mobetta Accounts to the engine:

1. `LogSender` no longer contains network code. `BlackBoxCore.sendLogs` does nothing. No crash logs or device data are uploaded.
2. The WhatsApp Play Integrity bridge experiment is disabled.
3. The engine manifest no longer sets `usesCleartextTraffic`.
4. Duplicate and non-Android permissions were removed from the engine manifest. The camera hardware feature is optional.

The engine also bundles or depends on:

- **Dobby** (Apache-2.0): prebuilt static native libraries in `Bcore/src/main/cpp/Dobby`.
- **xdl** (Apache-2.0): source in `Bcore/src/main/cpp/xdl`.
- **FreeReflection** by tiann (Apache-2.0): Maven dependency `com.github.tiann:FreeReflection`.
- **toml4j** (MIT): Maven dependency `com.moandjiezana.toml:toml4j`.
- **AndroidX AppCompat / Material Components** (Apache-2.0): Maven dependencies of the engine.

Mobetta Accounts does not use the BlackBox Reborn sample app, its ads or VIP features, its location spoofing UI, or its Xposed module features.
