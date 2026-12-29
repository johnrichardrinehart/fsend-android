# Build libfsend_jni.so as a Go c-shared JNI library for arm64-v8a Android,
# x86_64 Android, or the x86_64 Linux build host (for sandboxed JVM interop
# tests).
{
  lib,
  stdenv,
  pkgsCross,
  go_1_27,
  jdk17_headless,
  quirc,
  fsendSource,
  targetArch ? "android-arm64",
}:
let
  isAndroid = targetArch != "host";
  goArch = if targetArch == "android-arm64" then "arm64" else "amd64";
  ndkBin = "${pkgsCross.aarch64-android-prebuilt.stdenv.cc.cc}/bin";
  ndkTriple =
    if targetArch == "android-arm64" then "aarch64-linux-android28" else "x86_64-linux-android28";
  pname =
    if targetArch == "android-arm64" then
      "libfsend-jni-android"
    else if targetArch == "android-x86_64" then
      "libfsend-jni-android-x86_64"
    else
      "libfsend-jni-host";
  bridgeSrc = lib.fileset.toSource {
    root = ../..;
    fileset = lib.fileset.unions [
      ../../bridge
      ../../patches
    ];
  };
  ccBin = if isAndroid then "${ndkBin}/${ndkTriple}-clang" else "${stdenv.cc}/bin/cc";
  cxxBin = if isAndroid then "${ndkBin}/${ndkTriple}-clang++" else "${stdenv.cc}/bin/c++";
  arBin = if isAndroid then "${ndkBin}/llvm-ar" else "${stdenv.cc}/bin/ar";
in
stdenv.mkDerivation {
  inherit pname;
  inherit (fsendSource) version;

  src = fsendSource.upstreamSrc;
  inherit (fsendSource) patches;

  nativeBuildInputs = [ go_1_27 ];

  buildPhase = ''
    runHook preBuild

    export HOME="$TMPDIR"
    export GOCACHE="$TMPDIR/go-cache"
    export GOPATH="$TMPDIR/go-path"
    export GOPROXY=off
    export GOTOOLCHAIN=local
    mkdir -p "$TMPDIR/quirc-obj"
    for f in decode identify quirc version_db; do
      "${ccBin}" -O2 -fPIC -I"${quirc.src}/lib" -c "${quirc.src}/lib/$f.c" -o "$TMPDIR/quirc-obj/$f.o"
    done
    "${arBin}" rcs "$TMPDIR/libquirc.a" "$TMPDIR/quirc-obj"/*.o

    export CGO_ENABLED=1
    export CC="${ccBin}"
    export CXX="${cxxBin}"
    export CGO_CFLAGS="-O2 -Wall -Wextra -Werror -isystem ${quirc.src}/lib -I${jdk17_headless}/include -I${jdk17_headless}/include/linux"
    ${
      if isAndroid then
        ''
          export GOOS=android
          export GOARCH=${goArch}
          export CGO_LDFLAGS="-Wl,-z,max-page-size=16384 $TMPDIR/libquirc.a -lm"
        ''
      else
        ''
          export GOOS=linux
          export GOARCH=amd64
          export CGO_LDFLAGS="$TMPDIR/libquirc.a -lm"
        ''
    }

    cp -r --no-preserve=mode "${fsendSource.goModules}" vendor
    patch -p1 < "${bridgeSrc}/patches/0003-pion-mdns-android-anet.patch"
    cp "${bridgeSrc}"/bridge/mobile_engine.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/qrcode.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/jni_bridge.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/jni_bridge.c cmd/fsend/
    cp "${bridgeSrc}"/bridge/jni_bridge.h cmd/fsend/

    # -checklinkname=0 is required on Go 1.23+ for wlynxg/anet netlink bypass on Android.
    go build -mod=vendor -buildvcs=false -trimpath -buildmode=c-shared \
      -ldflags="-s -w -checklinkname=0 -X=github.com/polius/fsend/internal/version.Version=${fsendSource.version}" \
      -o libfsend_jni.so ./cmd/fsend

    runHook postBuild
  '';

  installPhase = ''
    runHook preInstall
    install -Dm755 libfsend_jni.so "$out/lib/libfsend_jni.so"
    runHook postInstall
  '';

  meta = {
    description =
      if isAndroid then
        "Android ${goArch} JNI shared library for fsend"
      else
        "Host x86_64-linux JNI shared library for fsend tests";
    license = lib.licenses.bsd0;
    platforms = [ "x86_64-linux" ];
  };
}
