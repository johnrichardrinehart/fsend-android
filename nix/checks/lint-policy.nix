{
  lib,
  runCommand,
  gnugrep,
  findutils,
}:
let
  src = lib.fileset.toSource {
    root = ../..;
    fileset = lib.fileset.unions [
      ../../.clang-format
      ../../.editorconfig
      ../../.envrc
      ../../.github
      ../../.gitignore
      ../../LICENSE
      ../../README.md
      ../../app
      ../../bridge
      ../../core
      ../../dev
      ../../flake.lock
      ../../flake.nix
      ../../nix
      ../../patches
      ../../renovate.json
      ../../scripts
    ];
  };
in
runCommand "fsend-android-lint-policy"
  {
    nativeBuildInputs = [
      findutils
      gnugrep
    ];
  }
  ''
    cd "${src}"

    forbidden_configs=(
      _typos.toml
      typos.toml
      .typos.toml
      .clang-tidy
      statix.toml
      .statix.toml
      .shellcheckrc
      .markdownlint.json
      .markdownlint.yaml
      .markdownlint-cli2.jsonc
      .yamllint
      .yamllint.yml
      .golangci.yml
      .golangci.yaml
      detekt.yml
      .detekt.yml
      .editorconfig-checker.json
    )
    for cfg in "''${forbidden_configs[@]}"; do
      if [[ -n "$(find . -name "$cfg" -print -quit)" ]]; then
        echo "Global linter configuration file is forbidden: $cfg" >&2
        exit 1
      fi
    done

    if grep -rnPq '[-]Wno-|[s]hellcheck\s+disable|[-]-exclude' nix/ scripts/ flake.nix dev/flake.nix; then
      echo "Global CLI linter exclusions are forbidden in Nix or shell files" >&2
      exit 1
    fi

    if grep -rnPq '//\s*[n]olint|NOLINT' bridge/; then
      echo "Linter suppressions are forbidden in bridge/" >&2
      exit 1
    fi

    touch "$out"
  ''
