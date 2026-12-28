# Lint the Go mobile engine with golangci-lint and the C JNI bridge with Clang
# C23 -Wall/-Wextra/-Wpedantic/-Werror and clang-tidy.
{
  lib,
  llvmPackages_latest,
  go_1_27,
  golangci-lint,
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
  cWarnFlags = lib.escapeShellArgs [
    "-std=c23"
    "-Werror"
    "-Wall"
    "-Wextra"
    "-Wpedantic"
    "-Wconversion"
    "-Wsign-conversion"
    "-Wshadow"
    "-Wstrict-prototypes"
    "-Wundef"
  ];
  tidyChecks = "bugprone-*,cert-*,clang-analyzer-*,misc-*,performance-*,portability-*";
in
llvmPackages_latest.stdenv.mkDerivation {
  name = "fsend-android-go-c-lint";
  src = fsendSource.upstreamSrc;
  inherit (fsendSource) patches;

  nativeBuildInputs = [
    go_1_27
    golangci-lint
    llvmPackages_latest.clang-tools
  ];

  buildPhase = ''
    runHook preBuild

    export HOME="$TMPDIR"
    export GOCACHE="$TMPDIR/go-cache"
    export GOPATH="$TMPDIR/go-path"
    export GOLANGCI_LINT_CACHE="$TMPDIR/golangci-cache"
    export GOPROXY=off
    export GOTOOLCHAIN=local
    mkdir -p "$TMPDIR/quirc-obj"
    for f in decode identify quirc version_db; do
      clang -O2 -I"${quirc.src}/lib" -c "${quirc.src}/lib/$f.c" -o "$TMPDIR/quirc-obj/$f.o"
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

    # Compile and static-analyze the C JNI layer under strict C23 warnings.
    clang -c ${cWarnFlags} \
      -isystem "${quirc.src}/lib" \
      -isystem "${jdk17_headless}/include" \
      -isystem "${jdk17_headless}/include/linux" \
      cmd/fsend/jni_bridge.c -o "$TMPDIR/jni_bridge.o"

    clang-tidy --warnings-as-errors='*' -checks='${tidyChecks}' \
      cmd/fsend/jni_bridge.c -- ${cWarnFlags} \
      -isystem "${quirc.src}/lib" \
      -isystem "${jdk17_headless}/include" \
      -isystem "${jdk17_headless}/include/linux"

    # Run upstream's full golangci-lint configuration plus extra strict checks
    # on cmd/fsend and internal/landisc + internal/transfer.
    golangci-lint run ./cmd/fsend ./internal/landisc ./internal/transfer

    runHook postBuild
  '';

  installPhase = ''
    touch "$out"
  '';
}
