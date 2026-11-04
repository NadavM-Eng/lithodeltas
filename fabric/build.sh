#!/bin/sh
# Build the Fabric mod jar (dist/lithodeltas-<version>.jar).
# Needs a JDK 25 and the Minecraft 26.2 / Fabric jars listed in fabric/classpath.txt
# (paths to the Modrinth App's copies, read-only).
set -e
cd "$(dirname "$0")/.."
JAVAC="${JDK25:-/usr/lib/jvm/java-25-openjdk-amd64}/bin/javac"
JAR="${JDK25:-/usr/lib/jvm/java-25-openjdk-amd64}/bin/jar"
VERSION=$(sed -n 's/.*"version": "\(.*\)".*/\1/p' fabric/resources/fabric.mod.json | head -1)
rm -rf build/fabric && mkdir -p build/fabric/classes/lithodeltas/defaults dist
"$JAVAC" --release 25 -encoding UTF-8 -cp "$(cat fabric/classpath.txt)" -d build/fabric/classes $(find core/src fabric/src -name "*.java")
cp fabric/resources/*.json build/fabric/classes/
cp -r fabric/resources/data build/fabric/classes/
cp -r fabric/resources/assets build/fabric/classes/
cp config/delta-lab.properties build/fabric/classes/lithodeltas/defaults/delta-lab.properties
cp config/mouths.properties build/fabric/classes/lithodeltas/defaults/world.properties
cp config/menu.properties build/fabric/classes/lithodeltas/defaults/menu.properties
mkdir -p build/fabric/classes/lithodeltas/defaults/presets && cp config/presets/*.properties build/fabric/classes/lithodeltas/defaults/presets/
"$JAR" cf "dist/lithodeltas-$VERSION.jar" -C build/fabric/classes .
echo "Built dist/lithodeltas-$VERSION.jar"
