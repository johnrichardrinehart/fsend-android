# Shared upstream polius/fsend v1.24.1 source, vendored Go modules, and Android
# compatibility patches.
{
  pkgs,
}:
let
  version = "1.24.1";

  upstreamSrc = pkgs.fetchFromGitHub {
    owner = "polius";
    repo = "fsend";
    tag = "v${version}";
    hash = "sha256-LH3EOtoqP+G40ZyNK9mTkAzG9zarwTlOzEgPjTHA6t0=";
  };

  vendorProbe = pkgs.buildGo127Module {
    pname = "fsend";
    inherit version;
    src = upstreamSrc;
    vendorHash = "sha256-ETOB3DtDbHBD+haa00AIhbyQUkONX/W7dcszGPWctok=";
    subPackages = [ "cmd/fsend" ];
  };
in
{
  inherit version upstreamSrc;
  inherit (vendorProbe) goModules;
  patches = [
    ../patches/0001-landisc-android-anet.patch
    ../patches/0002-transfer-android-fsync.patch
  ];
}
