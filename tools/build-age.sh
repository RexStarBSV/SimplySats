#!/usr/bin/env bash
# Rebuilds the bundled decryption tool (app/src/main/assets/decrypt) from source and compares it with the shipped files.
# age v1.2.1 (filippo.io/age, BSD-3-Clause), Go 1.27.4, CGO off, -trimpath, no build id. Needs network for the module download.
# The environment that changes the bytes is pinned below, so the person running this cannot change the result by accident.
set -euo pipefail
REPO=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$(mktemp -d)}
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
command -v go >/dev/null || { echo "Go 1.27.4 is needed"; exit 1; }
go version | grep -q 'go1.27.4' || echo "warning: not Go 1.27.4, the bytes may differ"
W=$(mktemp -d); cd "$W"
export CGO_ENABLED=0 GOAMD64=v1 GOARM64=v8.0 GOFLAGS= GOTOOLCHAIN=local
go mod init rebuild >/dev/null 2>&1
go get filippo.io/age/cmd/age@v1.2.1 >/dev/null
for t in linux/amd64 linux/arm64 windows/amd64 darwin/amd64 darwin/arm64; do
  os=${t%/*}; arch=${t#*/}; ext=""; [ "$os" = windows ] && ext=.exe
  GOOS=$os GOARCH=$arch go build -trimpath -ldflags="-s -w -buildid=" -o "$OUT/age-$os-$arch$ext" filippo.io/age/cmd/age
done
cd "$OUT" && sha256sum age-* | diff - "$REPO/app/src/main/assets/decrypt/SHA256SUMS" && echo "identical to the shipped files"
