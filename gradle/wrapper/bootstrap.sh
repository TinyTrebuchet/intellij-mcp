#!/usr/bin/env bash
# Downloads gradle-wrapper.jar when it's absent (e.g. after a fresh clone on
# GitLab instances that prohibit committing .jar files).
#
# Usage:  ./gradle/wrapper/bootstrap.sh
#         # then use ./gradlew as usual.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$SCRIPT_DIR/gradle-wrapper.jar"
PROPERTIES="$SCRIPT_DIR/gradle-wrapper.properties"

if [[ -f "$JAR" ]]; then
    echo "gradle-wrapper.jar already exists – nothing to do."
    exit 0
fi

if [[ ! -f "$PROPERTIES" ]]; then
    echo "ERROR: gradle-wrapper.properties not found at $PROPERTIES" >&2
    exit 1
fi

GRADLE_VERSION=$(sed -n 's/.*gradle-\([0-9][0-9.]*\)-.*/\1/p' "$PROPERTIES")
if [[ -z "$GRADLE_VERSION" ]]; then
    echo "ERROR: Could not determine Gradle version from $PROPERTIES" >&2
    exit 1
fi

# GitHub tags use full semver (e.g. v8.13.0), but the distribution URL may
# omit the patch (e.g. gradle-8.13-bin.zip). Append .0 if needed.
DOT_COUNT=$(echo "$GRADLE_VERSION" | tr -cd '.' | wc -c | tr -d ' ')
if [[ "$DOT_COUNT" -lt 2 ]]; then
    GRADLE_VERSION="${GRADLE_VERSION}.0"
fi

WRAPPER_JAR_URL="https://raw.githubusercontent.com/gradle/gradle/v${GRADLE_VERSION}/gradle/wrapper/gradle-wrapper.jar"

echo "Downloading gradle-wrapper.jar for Gradle ${GRADLE_VERSION}..."
echo "  URL: $WRAPPER_JAR_URL"

if ! curl -fsSL -o "$JAR" "$WRAPPER_JAR_URL"; then
    rm -f "$JAR"
    echo "ERROR: Download failed. You can also run 'gradle wrapper' if Gradle is installed." >&2
    exit 1
fi

echo "Done – $(wc -c < "$JAR" | tr -d ' ') bytes written to $JAR"
