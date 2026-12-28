# Reference upstream polius/fsend CLI binary used by sandboxed JNI interop tests.
{
  lib,
  buildGo127Module,
  fsendSource,
}:
buildGo127Module {
  pname = "fsend";
  inherit (fsendSource) version;
  src = fsendSource.upstreamSrc;
  vendorHash = "sha256-ETOB3DtDbHBD+haa00AIhbyQUkONX/W7dcszGPWctok=";
  subPackages = [ "cmd/fsend" ];
  doCheck = false;
  ldflags = [
    "-s"
    "-w"
    "-X=github.com/polius/fsend/internal/version.Version=${fsendSource.version}"
  ];
  meta = {
    description = "Reference polius/fsend CLI binary";
    license = lib.licenses.mit;
    mainProgram = "fsend";
    platforms = [ "x86_64-linux" ];
  };
}
