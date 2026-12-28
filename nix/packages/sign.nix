{
  writeShellApplication,
  coreutils,
  gnugrep,
  jdk17_headless,
  android,
}:
writeShellApplication {
  name = "fsend-android-sign";
  runtimeInputs = [
    coreutils
    gnugrep
    jdk17_headless
  ];
  runtimeEnv.APKSIGNER = "${android.buildTools}/apksigner";
  text = builtins.readFile ../../scripts/sign.sh;
}
