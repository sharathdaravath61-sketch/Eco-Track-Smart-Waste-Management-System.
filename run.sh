#!/bin/sh
cd "$(dirname "$0")"
mkdir -p out && javac -d out src/com/ecotrack/*.java && java -cp out com.ecotrack.App "${1:-8080}"
