# Shared Android SDK definition for APK compilation, signing, installation, and
# the development shell.
{ pkgs }:
let
  compileSdk = "36";
  buildToolsVersion = "37.0.0";

  composition = pkgs.androidenv.composeAndroidPackages {
    platformVersions = [ compileSdk ];
    buildToolsVersions = [ buildToolsVersion ];
    includeCmake = false;
    toolsVersion = null;
  };

  buildToolsPackage = builtins.head composition.build-tools;
  platformPackage = builtins.head composition.platforms;
  sdk = composition.androidsdk;
in
{
  inherit compileSdk sdk;
  sdkRoot = "${sdk}/libexec/android-sdk";
  minSdk = 28;
  targetSdk = 36;
  androidJar = "${platformPackage}/libexec/android-sdk/platforms/android-${compileSdk}/android.jar";
  buildTools = "${buildToolsPackage}/libexec/android-sdk/build-tools/${buildToolsVersion}";
  platformTools = composition.platform-tools;
}
