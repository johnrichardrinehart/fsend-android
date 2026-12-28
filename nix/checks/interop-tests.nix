# Compile core Kotlin classes and execute bidirectional JNI <-> fsend CLI
# interoperability tests inside the Nix sandbox.
{
  lib,
  stdenvNoCC,
  jdk17_headless,
  kotlin,
  fsendCli,
  libfsendJniHost,
}:
stdenvNoCC.mkDerivation {
  name = "fsend-android-interop-tests";

  src = lib.fileset.toSource {
    root = ../..;
    fileset = ../../core;
  };

  nativeBuildInputs = [
    jdk17_headless
    kotlin
  ];

  buildPhase = ''
    runHook preBuild

    kotlinc -Werror -Wextra -jvm-target 17 \
      -classpath ${kotlin}/lib/kotlin-test.jar \
      -d build core/src core/test

    FSEND_CLI_BIN="${fsendCli}/bin/fsend" \
      java \
      -Djava.library.path="${libfsendJniHost}/lib" \
      -classpath build:${kotlin}/lib/kotlin-stdlib.jar:${kotlin}/lib/kotlin-test.jar \
      dev.johnrinehart.fsend.core.TestMainKt

    runHook postBuild
  '';

  installPhase = ''
    touch "$out"
  '';
}
