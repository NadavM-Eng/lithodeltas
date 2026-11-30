#!/bin/sh
# Build the Fabric mod jar (dist/lithodeltas-<version>.jar). Same as: python3 fabric/build.py
set -e
exec python3 "$(dirname "$0")/build.py"
