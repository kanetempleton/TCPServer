#!/bin/bash
# Compile the server into build/classes. Needs a JDK, version 11 or newer.
set -e
cd "$(dirname "$0")"
rm -rf build/classes
mkdir -p build/classes
javac --release 11 -nowarn -d build/classes $(find src -name '*.java')
echo "Built. Start it with ./run.sh"
