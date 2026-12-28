# Run detekt static analysis on Kotlin sources with zero global exclusions.
{
  lib,
  stdenvNoCC,
  detekt,
}:
stdenvNoCC.mkDerivation {
  name = "fsend-android-kotlin-lint";

  src = lib.fileset.toSource {
    root = ../..;
    fileset = lib.fileset.unions [
      ../../app/src
      ../../core
    ];
  };

  nativeBuildInputs = [ detekt ];

  buildPhase = ''
    runHook preBuild
    detekt --build-upon-default-config --input core/src,core/test,app/src
    runHook postBuild
  '';

  installPhase = ''
    touch "$out"
  '';
}
