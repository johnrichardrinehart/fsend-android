{
  description = "Android client for polius/fsend peer-to-peer encrypted file transfer";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

    flake-parts = {
      url = "github:hercules-ci/flake-parts";
      inputs.nixpkgs-lib.follows = "nixpkgs";
    };
  };

  outputs =
    inputs@{ flake-parts, ... }:
    flake-parts.lib.mkFlake { inherit inputs; } {
      # Google publishes Android SDK build-tools and NDK prebuilts for x86_64 Linux.
      systems = [ "x86_64-linux" ];

      imports = [ inputs.flake-parts.flakeModules.partitions ];

      perSystem =
        {
          android,
          config,
          fsendSource,
          pkgs,
          system,
          ...
        }:
        {
          _module.args = {
            pkgs = import ./nix/nixpkgs.nix {
              inherit (inputs) nixpkgs;
              inherit system;
            };
            android = import ./nix/android.nix { inherit pkgs; };
            fsendSource = import ./nix/fsend-source.nix { inherit pkgs; };
          };

          packages = {
            default = config.packages.fsend-android;
            fsend-android = pkgs.callPackage ./nix/packages/fsend-android.nix {
              inherit android;
              libfsendJniAndroid = config.packages.libfsend-jni-android;
            };
            fsend-cli = pkgs.callPackage ./nix/packages/fsend-cli.nix { inherit fsendSource; };
            libfsend-jni-android = pkgs.callPackage ./nix/packages/libfsend-jni.nix {
              inherit fsendSource;
              targetAndroid = true;
            };
            libfsend-jni-host = pkgs.callPackage ./nix/packages/libfsend-jni.nix {
              inherit fsendSource;
              targetAndroid = false;
            };
            sign = pkgs.callPackage ./nix/packages/sign.nix { inherit android; };
            install = pkgs.callPackage ./nix/packages/install.nix {
              fsendAndroid = config.packages.fsend-android;
              inherit (config.packages) sign;
            };
          };

          apps = {
            sign = {
              type = "app";
              program = pkgs.lib.getExe config.packages.sign;
              meta.description = "Sign the fsend-android APK";
            };
            install = {
              type = "app";
              program = pkgs.lib.getExe config.packages.install;
              meta.description = "Sign fsend-android and install it on a connected Android device over adb";
            };
          };
        };

      # Isolate development tools from package consumers.
      partitionedAttrs = {
        checks = "dev";
        devShells = "dev";
        formatter = "dev";
      };

      partitions.dev = {
        extraInputsFlake = ./dev;
        module = import ./nix/flake/dev-partition.nix;
      };
    };
}
