# fsend-android

`fsend-android` is a native Android client for
[`polius/fsend`](https://github.com/polius/fsend) v1.24.1. It supports
share-code pairing with post-quantum CPaceOQUAKE authentication, LAN mDNS
discovery, ICE UDP hole-punching, HTTPS TCP-443 relay fallback, and
BLAKE3-verified resume.

## Architecture

- **`bridge/`** builds `polius/fsend` v1.24.1 and `quirc` into a Go and C23
  `c-shared` JNI library (`libfsend_jni.so`) for `arm64-v8a` and `x86_64` with
  QR encoding, grayscale camera QR decoding, and three Android patches in
  `patches/`:
  1. `0001-landisc-android-anet.patch` routes `internal/landisc` interface
     enumeration through `wlynxg/anet` under Android 11+ SELinux `AF_NETLINK`
     restrictions.
  2. `0002-transfer-android-fsync.patch` runs parallel per-file `fsync` calls
     on Android instead of whole-partition `syncfs(2)`.
  3. `0003-pion-mdns-android-anet.patch` routes `pion/mdns/v2` multicast
     interface address lookups through `wlynxg/anet`.
- **`core/`** defines the JVM JNI bindings, `fsend://` and `https://` QR URI
  helpers, and a pure-Kotlin JSON protocol codec. `checks.interop-tests` tests
  both directions and QR round-trip decoding against the upstream `fsend` CLI
  inside the Nix sandbox.
- **`app/`** implements the Android UI (`Send`, `Receive`, and `Settings`), QR
  code generation and live `Camera2` QR scanning, `fsend://` and HTTPS App
  Links, Share Sheet support (`ACTION_SEND` and `ACTION_SEND_MULTIPLE`),
  one-tap file opening via `MediaStore.Downloads` and `FsendFileProvider`, and
  a `dataSync` Foreground Service (`WakeLock`, `WifiLock`, and
  `MulticastLock`). Transfers use `fsend.sh:443` by default and store per-host
  custom relay passwords encrypted in `AndroidKeyStore`.

## Build and Install

Signed `arm64-v8a`, `x86_64`, and `universal` APKs are published on
[GitHub Releases](https://github.com/johnrichardrinehart/fsend-android/releases).

Build the unsigned 16-KiB-aligned universal (`arm64-v8a` + `x86_64`) or
per-ABI APKs from source:

```bash
nix build github:johnrichardrinehart/fsend-android
nix build github:johnrichardrinehart/fsend-android#fsend-android-arm64-v8a
nix build github:johnrichardrinehart/fsend-android#fsend-android-x86_64
```

Sign and install the `arm64-v8a` APK onto a USB-connected Android device over
`adb`:

```bash
nix run github:johnrichardrinehart/fsend-android#install
```

## Development and Verification

Run all formatters, static analyzers, Go `-race` tests, and JVM-to-CLI
interoperability checks:

```bash
nix flake check --print-build-logs github:johnrichardrinehart/fsend-android
nix develop github:johnrichardrinehart/fsend-android
```

## License

This project uses the Zero-Clause BSD license. See [`LICENSE`](LICENSE).
