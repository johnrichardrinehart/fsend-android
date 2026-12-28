# fsend-android

`fsend-android` is a native Android client for
[`polius/fsend`](https://github.com/polius/fsend) v1.24.1. It supports
share-code pairing with post-quantum CPaceOQUAKE authentication, LAN mDNS
discovery, ICE UDP hole-punching, HTTPS TCP-443 relay fallback, and
BLAKE3-verified resume.

## Architecture

- **`bridge/`** builds `polius/fsend` v1.24.1 as a Go `c-shared` JNI library
  (`libfsend_jni.so`) with three Android patches in `patches/`:
  1. `0001-landisc-android-anet.patch` routes `internal/landisc` interface
     enumeration through `wlynxg/anet` under Android 11+ SELinux `AF_NETLINK`
     restrictions.
  2. `0002-transfer-android-fsync.patch` runs parallel per-file `fsync` calls
     on Android instead of whole-partition `syncfs(2)`.
  3. `0003-pion-mdns-android-anet.patch` routes `pion/mdns/v2` multicast
     interface address lookups through `wlynxg/anet`.
- **`core/`** defines the JVM JNI bindings and a pure-Kotlin JSON protocol
  codec. `checks.interop-tests` tests both directions against the upstream
  `fsend` CLI inside the Nix sandbox.
- **`app/`** implements the Android UI, Share Sheet receiver (`ACTION_SEND` and
  `ACTION_SEND_MULTIPLE`), and `dataSync` Foreground Service (`WakeLock`,
  `WifiLock`, and `MulticastLock`). Transfers pair through
  `fsend.johnrinehart.dev:443` with an `AndroidKeyStore`-encrypted server
  password and export received files to `Downloads/fsend/` via
  `MediaStore.Downloads`.

## Build and Install

Build the unsigned 16-KiB-aligned `arm64-v8a` APK:

```bash
nix build github:johnrichardrinehart/fsend-android
```

Sign and install the APK onto a USB-connected Android device over `adb`:

```bash
nix run github:johnrichardrinehart/fsend-android#install
```

## Development and Verification

Run all formatters, static analyzers, Go `-race` tests, and JVM-to-CLI
interoperability checks:

```bash
nix fmt github:johnrichardrinehart/fsend-android
nix flake check --print-build-logs github:johnrichardrinehart/fsend-android
nix develop github:johnrichardrinehart/fsend-android
```

## License

This project uses the Zero-Clause BSD license. See [`LICENSE`](LICENSE).
