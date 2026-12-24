#!/bin/sh
# Reconstruit gradle/wrapper/gradle-wrapper.jar depuis sa copie texte
# base64 versionnée (le dépôt public ne contient aucun binaire).
# À lancer une seule fois après un clone frais, avant ./gradlew.
set -eu
cd "$(dirname "$0")"
if [ -f gradle/wrapper/gradle-wrapper.jar ]; then
    echo "gradle-wrapper.jar déjà présent, rien à faire."
    exit 0
fi
base64 -d gradle/wrapper/gradle-wrapper.jar.b64 > gradle/wrapper/gradle-wrapper.jar
echo "gradle-wrapper.jar reconstruit."
