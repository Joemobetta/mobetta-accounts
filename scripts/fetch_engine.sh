#!/usr/bin/env bash
# Fetch the pinned BlackBox Reborn engine source and apply Mobetta Accounts patches.
# Run this once from the project root before a local Gradle build.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PIN="7b86a9d62a974650e0659825758931cd91140827"
URL="https://github.com/fdavids77/BlackBoxReborn.git"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

git init -q "$TMP/engine"
git -C "$TMP/engine" remote add origin "$URL"
git -C "$TMP/engine" fetch -q --depth 1 origin "$PIN"
git -C "$TMP/engine" checkout -q FETCH_HEAD

rm -rf "$ROOT/Bcore" "$ROOT/black-reflection" "$ROOT/compiler"
cp -r "$TMP/engine/Bcore" "$TMP/engine/black-reflection" "$TMP/engine/compiler" "$ROOT/"
python3 "$ROOT/scripts/prepare_engine.py"
python3 "$ROOT/scripts/clone_readiness_patch.py"
echo "Engine source ready."
