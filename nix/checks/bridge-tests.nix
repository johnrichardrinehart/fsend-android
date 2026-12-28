# Execute Go mobile engine unit and end-to-end transfer tests offline in the
# Nix sandbox.
{
  lib,
  stdenv,
  go_1_27,
  jdk17_headless,
  quirc,
  fsendSource,
}:
let
  bridgeSrc = lib.fileset.toSource {
    root = ../..;
    fileset = lib.fileset.unions [
      ../../bridge
      ../../patches
    ];
  };
in
stdenv.mkDerivation {
  name = "fsend-android-bridge-tests";
  src = fsendSource.upstreamSrc;
  inherit (fsendSource) patches;

  nativeBuildInputs = [ go_1_27 ];

  buildPhase = ''
    runHook preBuild

    export HOME="$TMPDIR"
    export XDG_CONFIG_HOME="$TMPDIR/config"
    export XDG_CACHE_HOME="$TMPDIR/cache"
    export GOCACHE="$TMPDIR/go-cache"
    export GOPATH="$TMPDIR/go-path"
    export GOPROXY=off
    export GOTOOLCHAIN=local
    mkdir -p "$TMPDIR/quirc-obj"
    for f in decode identify quirc version_db; do
      cc -O2 -I"${quirc.src}/lib" -c "${quirc.src}/lib/$f.c" -o "$TMPDIR/quirc-obj/$f.o"
    done
    ar rcs "$TMPDIR/libquirc.a" "$TMPDIR/quirc-obj"/*.o

    export CGO_ENABLED=1
    export CGO_CFLAGS="-isystem ${quirc.src}/lib -I${jdk17_headless}/include -I${jdk17_headless}/include/linux"
    export CGO_LDFLAGS="$TMPDIR/libquirc.a -lm"

    cp -r --no-preserve=mode "${fsendSource.goModules}" vendor
    patch -p1 < "${bridgeSrc}/patches/0003-pion-mdns-android-anet.patch"
    cp "${bridgeSrc}"/bridge/mobile_engine.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/qrcode.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/mobile_engine_test.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/jni_bridge.go cmd/fsend/
    cp "${bridgeSrc}"/bridge/jni_bridge.c cmd/fsend/
    cp "${bridgeSrc}"/bridge/jni_bridge.h cmd/fsend/

    go test -mod=vendor -race -v ./cmd/fsend -run '^TestMobile'
    go test -mod=vendor -v ./internal/landisc

    runHook postBuild
  '';

  installPhase = ''
    touch "$out"
  '';
}
