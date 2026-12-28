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
            fsendSource = import ./nix/fsend-source.nix { inherit pkgs; };
          };

          packages = {
            fsend-cli = pkgs.callPackage ./nix/packages/fsend-cli.nix { inherit fsendSource; };
            libfsend-jni-android = pkgs.callPackage ./nix/packages/libfsend-jni.nix {
              inherit fsendSource;
              targetAndroid = true;
            };
            libfsend-jni-host = pkgs.callPackage ./nix/packages/libfsend-jni.nix {
              inherit fsendSource;
              targetAndroid = false;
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
