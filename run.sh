#!/bin/bash
# Run the server.  Usage: ./run.sh [port] [bind-address] [data-directory]
# Defaults: port 10000, every interface, ./data
set -e
cd "$(dirname "$0")"
[ -d build/classes/server ] || ./build.sh
exec java -cp build/classes server.Main "$@"
