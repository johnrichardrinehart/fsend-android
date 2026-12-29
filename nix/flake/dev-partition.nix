{ inputs, ... }:
{
  imports = [
    inputs.git-hooks.flakeModule
    inputs.treefmt-nix.flakeModule
  ];

  perSystem =
    {
      android,
      config,
      fsendSource,
      pkgs,
      ...
    }:
    {
      treefmt = {
        projectRootFile = "flake.nix";
        flakeCheck = false;
        programs = {
          actionlint.enable = true;
          clang-format.enable = true;
          deadnix.enable = true;
          gofumpt.enable = true;
          ktfmt.enable = true;
          nixfmt.enable = true;
          prettier.enable = true;
          shellcheck.enable = true;
          shfmt.enable = true;
          statix.enable = true;
          typos.enable = true;
          xmllint.enable = true;
          yamllint = {
            enable = true;
            settings = {
              extends = "default";
              rules = {
                # Match Prettier YAML inline-comment spacing and Renovate digest lines.
                comments.min-spaces-from-content = 1;
                document-start = "disable";
                line-length.max = 120;
                truthy.allowed-values = [
                  "true"
                  "false"
                  "on"
                  "off"
                ];
              };
            };
          };
        };
        settings.formatter = {
          ktfmt.options = [ "--kotlinlang-style" ];
          markdownlint = {
            command = "${pkgs.markdownlint-cli2}/bin/markdownlint-cli2";
            includes = [ "*.md" ];
          };
          shellcheck.includes = [
            "*.sh"
            ".envrc"
          ];
          shfmt.includes = [
            "*.sh"
            ".envrc"
          ];
        };
      };

      pre-commit.settings.hooks = {
        treefmt.enable = true;
        check-added-large-files.enable = true;
        check-merge-conflicts.enable = true;

        flake-check-before-push = {
          enable = true;
          name = "authoritative Nix checks";
          entry = "${pkgs.nix}/bin/nix flake check --print-build-logs";
          always_run = true;
          pass_filenames = false;
          require_serial = true;
          stages = [ "pre-push" ];
        };
      };

      checks = {
        inherit (config.packages)
          fsend-android
          fsend-android-arm64-v8a
          fsend-android-x86_64
          fsend-cli
          libfsend-jni-android
          libfsend-jni-android-x86_64
          libfsend-jni-host
          sign
          install
          ;
        lint-policy = pkgs.callPackage ../checks/lint-policy.nix { };
        go-lint = pkgs.callPackage ../checks/go-lint.nix { inherit fsendSource; };
        bridge-tests = pkgs.callPackage ../checks/bridge-tests.nix { inherit fsendSource; };
        kotlin-lint = pkgs.callPackage ../checks/kotlin-lint.nix { };
        interop-tests = pkgs.callPackage ../checks/interop-tests.nix {
          fsendCli = config.packages.fsend-cli;
          libfsendJniHost = config.packages.libfsend-jni-host;
        };
      };

      devShells.default = pkgs.mkShell {
        packages = [
          android.sdk
          pkgs.android-tools
          pkgs.detekt
          pkgs.go_1_27
          pkgs.gofumpt
          pkgs.golangci-lint
          pkgs.gopls
          pkgs.jdk17_headless
          pkgs.kotlin
          pkgs.kotlin-language-server
          pkgs.llvmPackages_latest.clang-tools
          pkgs.nixd
        ];
        env = {
          ANDROID_HOME = android.sdkRoot;
          ANDROID_SDK_ROOT = android.sdkRoot;
        };
        shellHook = config.pre-commit.installationScript;
      };
    };
}
