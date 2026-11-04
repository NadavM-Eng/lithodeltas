#!/usr/bin/env bash
# Build projects/lithodeltas/dist/delta-lab.jar (needs a JDK 17+). Same steps as build.bat.
set -e
cd "$(dirname "$0")"
rm -rf build && mkdir -p build/classes dist
javac --release 17 -encoding UTF-8 -d build/classes $(find core/src lab/src -name '*.java')
mkdir -p build/classes/web && cp lab/web/* build/classes/web/
printf 'Main-Class: net.lithodeltas.lab.DeltaLab\n' > build/manifest.txt
jar cfm dist/delta-lab.jar build/manifest.txt -C build/classes .
echo "Built dist/delta-lab.jar"
