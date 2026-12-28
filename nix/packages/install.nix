{
  writeShellApplication,
  coreutils,
  android-tools,
  fsendAndroid,
  sign,
}:
writeShellApplication {
  name = "fsend-android-install";
  runtimeInputs = [
    coreutils
    android-tools
    sign
  ];
  runtimeEnv.FSEND_ANDROID_UNSIGNED_APK = "${fsendAndroid}/fsend-android-unsigned.apk";
  text = builtins.readFile ../../scripts/install.sh;
}
