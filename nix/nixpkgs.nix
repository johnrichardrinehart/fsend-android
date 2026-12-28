# Shared nixpkgs instance for the root flake and the development partition.
# Allow only Android SDK and NDK unfree packages identified by upstream metadata.
{ nixpkgs, system }:
import nixpkgs {
  inherit system;
  config = {
    android_sdk.accept_license = true;
    allowUnfreePredicate =
      pkg:
      let
        homepage = pkg.meta.homepage or "";
        pname = pkg.pname or pkg.name or "";
      in
      homepage == "https://developer.android.com/tools"
      || homepage == "https://developer.android.com/ndk"
      || builtins.match ".*android-ndk.*" pname != null;
  };
}
