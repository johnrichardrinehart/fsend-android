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
        { system, ... }:
        {
          _module.args.pkgs = import ./nix/nixpkgs.nix {
            inherit (inputs) nixpkgs;
            inherit system;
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
