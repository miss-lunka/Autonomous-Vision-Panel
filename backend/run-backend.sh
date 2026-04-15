#!/bin/sh
set -eu

SCRIPT_DIR="$(CDPATH= cd -- "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)"
OUT_DIR="$SCRIPT_DIR/out"

echo "Compiling current backend sources..."
rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

find "$SCRIPT_DIR/src/main/java" -name '*.java' | sort > "$OUT_DIR/.sources"
javac -d "$OUT_DIR" @"$OUT_DIR/.sources"

echo "Starting current backend build..."
exec java -cp "$OUT_DIR" kz.diploma.robot.RobotControlApplication
