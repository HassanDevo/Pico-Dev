# Pico Dev

Pico Dev is a native Android (Kotlin + Jetpack Compose) coding workspace: AI agents, a Linux
terminal, an editor, a browser, mini apps and a desktop companion, all in one app.

## What this project is

- Complete Kotlin/Compose source tree, released as **Pico Dev 3.0.0** (version code 174).
- The Termux terminal and am sources are vendored in this tree: no Git submodules are needed.
- The Go IDE bridge and the Network Interceptor engine are built by Gradle; a Go toolchain
  (1.26.12 or newer) is part of the build environment.
- `applicationId` is `ai.picodev` (10 characters, matching the Termux relocation assumption).
- Kotlin package names are `ai.picodev.*`, the same internal namespace as earlier Pico Dev
  releases, so saved data, mini apps and the PC bridge keep working.

## Build

```sh
cd "Pico Dev"
./gradlew :app:assembleDebug --no-daemon
```

Output: `app/build/outputs/apk/debug/picoDev-debug.apk` (packaged as `PicoDev-v3.0.0.apk`)

The debug build is signed with the bundled debug key (`app/debug.keystore`). The release signing block
still expects a release keystore and is not used for local builds.

A cloud build is also available through `.github/workflows/build-debug.yml` on GitHub Actions.

## Branding

Pico Dev's logo is stored at `docs/readme/icon.png` and `docs/readme/icon.svg`; the README, the
launcher icons and the documentation site use it. The source tree is self-contained.

## Status

See `BUILD_STATUS.md` for the build/fix log and `FEATURES.md` for the feature inventory.
