# Build an unsigned, 16-KiB-page-aligned Android APK bundling the requested
# Go and C JNI ABI libraries directly with aapt2, javac, kotlinc, d8, and
# zipalign.
{
  lib,
  stdenvNoCC,
  jdk17_headless,
  kotlin,
  zip,
  android,
  jniLibs,
  variant ? "universal",
}:
let
  copyJniCommands = lib.concatStringsSep "\n" (
    lib.mapAttrsToList (abi: drv: ''
      mkdir -p "build/apk-extra/lib/${abi}"
      cp -L "${drv}/lib/libfsend_jni.so" "build/apk-extra/lib/${abi}/libfsend_jni.so"
      chmod 0755 "build/apk-extra/lib/${abi}/libfsend_jni.so"
    '') jniLibs
  );
in
stdenvNoCC.mkDerivation {
  pname = if variant == "universal" then "fsend-android" else "fsend-android-${variant}";
  version = "0.1.0";
  versionCode = 1;

  src = lib.fileset.toSource {
    root = ../..;
    fileset = lib.fileset.unions [
      ../../app
      ../../core/src
    ];
  };

  nativeBuildInputs = [
    jdk17_headless
    kotlin
    zip
  ];

  buildPhase = ''
    runHook preBuild

    mkdir -p build/gen build/classes build/dex build/apk-extra
    ${copyJniCommands}

    ${android.buildTools}/aapt2 compile --dir app/res -o build/resources.zip
    ${android.buildTools}/aapt2 link \
      -I ${android.androidJar} \
      --manifest app/AndroidManifest.xml \
      --warn-manifest-validation \
      --min-sdk-version ${toString android.minSdk} \
      --target-sdk-version ${toString android.targetSdk} \
      --version-code "$versionCode" \
      --version-name "$version" \
      --java build/gen \
      -o build/linked.apk \
      build/resources.zip

    find build/gen -name '*.java' -print0 \
      | xargs -0 javac --release 17 -nowarn -d build/classes

    kotlinc \
      -Werror \
      -Wextra \
      -no-jdk \
      -no-reflect \
      -jvm-target 17 \
      -classpath ${android.androidJar}:build/classes \
      -d build/classes \
      core/src app/src

    jar --create --file build/classes.jar -C build/classes .
    ${android.buildTools}/d8 \
      --release \
      --min-api ${toString android.minSdk} \
      --lib ${android.androidJar} \
      --output build/dex \
      build/classes.jar ${kotlin}/lib/kotlin-stdlib.jar

    cp build/linked.apk build/unaligned.apk
    touch --date=@$SOURCE_DATE_EPOCH build/dex/classes.dex
    (cd build/dex && zip -X -q ../unaligned.apk classes.dex)
    find build/apk-extra -exec touch --date=@$SOURCE_DATE_EPOCH {} +
    # Store native .so uncompressed (-0) for 16 KiB direct mmap alignment.
    (cd build/apk-extra && zip -0 -X -q -r ../unaligned.apk lib)
    ${android.buildTools}/zipalign -P 16 -f 4 build/unaligned.apk build/fsend-android-unsigned.apk
    ${android.buildTools}/zipalign -P 16 -c -v 4 build/fsend-android-unsigned.apk >/dev/null

    runHook postBuild
  '';

  installPhase = ''
    runHook preInstall
    install -Dm444 build/fsend-android-unsigned.apk "$out/fsend-android-${variant}-unsigned.apk"
    ln -s "fsend-android-${variant}-unsigned.apk" "$out/fsend-android-unsigned.apk"
    runHook postInstall
  '';

  meta = {
    description = "Unsigned fsend Android APK (${variant})";
    license = lib.licenses.bsd0;
    platforms = [ "x86_64-linux" ];
  };
}
