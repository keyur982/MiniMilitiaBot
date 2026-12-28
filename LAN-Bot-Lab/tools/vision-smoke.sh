#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac -d "$tmp" app/src/main/java/dev/keyur/lanbotlab/VisionEngine.java tools/VisionEngineSmoke.java
java -cp "$tmp" dev.keyur.lanbotlab.VisionEngineSmoke
