#!/usr/bin/env bash
set -eu

# Builds the Reckoning native-all artifact from the release matching the
# community client and installs it under the released Maven coordinate.

ROOT_DIR=$(git -C "$(dirname "$0")/.." rev-parse --show-toplevel)
RECKONING_SOURCE=${RECKONING_SOURCE:-"$ROOT_DIR/../del2"}
WORKTREE=${RECKONING_NATIVE_WORKTREE:-"$ROOT_DIR/target/reckoning-native-0.0.18"}
TOOLCHAINS=${RECKONING_TOOLCHAINS:-/tmp/reckoning-native-toolchains.xml}
VERSION=0.0.18
TAG=v$VERSION

if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    JAVA25_HOME=${JAVA25_HOME:-$(/usr/libexec/java_home -v 25 2>/dev/null || true)}
else
    JAVA25_HOME=${JAVA25_HOME:-${JAVA_HOME_25:-${JAVA_HOME:-}}}
fi

if [ -z "$JAVA25_HOME" ] || [ ! -d "$JAVA25_HOME" ]; then
    printf 'Java 25 home not found. Set JAVA25_HOME.\n' >&2
    exit 1
fi

printf '%s\n' \
    '<?xml version="1.0" encoding="UTF-8"?>' \
    '<toolchains>' \
    '  <toolchain>' \
    '    <type>jdk</type>' \
    '    <provides><version>25</version></provides>' \
    "    <configuration><jdkHome>$JAVA25_HOME</jdkHome></configuration>" \
    '  </toolchain>' \
    '</toolchains>' > "$TOOLCHAINS"

if [ ! -d "$RECKONING_SOURCE/.git" ]; then
    printf 'Reckoning checkout not found: %s\n' "$RECKONING_SOURCE" >&2
    printf 'Set RECKONING_SOURCE to the Reckoning repository path.\n' >&2
    exit 1
fi

if [ -e "$WORKTREE/.git" ]; then
    WORKTREE_COMMIT=$(git -C "$WORKTREE" describe --tags --exact-match 2>/dev/null || true)
    if [ "$WORKTREE_COMMIT" != "$TAG" ]; then
        printf 'Existing worktree is not %s: %s\n' "$TAG" "$WORKTREE" >&2
        exit 1
    fi
else
    git -C "$RECKONING_SOURCE" worktree add --detach "$WORKTREE" "$TAG"
fi

export MAVEN_OPTS="${MAVEN_OPTS:-} -XX:TieredStopAtLevel=1"

mvn -q -t "$TOOLCHAINS" -f "$WORKTREE/pom.xml" -pl native-all -am -DskipTests package

NATIVE_ALL_JAR="$WORKTREE/native-all/target/native-all-$VERSION.jar"
if [ ! -f "$NATIVE_ALL_JAR" ]; then
    NATIVE_ALL_JAR="$WORKTREE/native-all/target/native-all-$VERSION-SNAPSHOT.jar"
fi
if [ ! -f "$NATIVE_ALL_JAR" ]; then
    printf 'native-all JAR was not created: %s\n' "$NATIVE_ALL_JAR" >&2
    exit 1
fi

if ! jar tf "$NATIVE_ALL_JAR" | grep -q 'META-INF/native/.*/libreckoning_tensor2\.'; then
    printf 'native-all JAR does not contain libreckoning_tensor2: %s\n' "$NATIVE_ALL_JAR" >&2
    exit 1
fi

# Install this local test-only replacement for the published native-all JAR.
mvn -q org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file \
    -Dfile="$NATIVE_ALL_JAR" \
    -DgroupId=io.teknek.reckoning \
    -DartifactId=native-all \
    -Dversion="$VERSION" \
    -Dpackaging=jar \
    -DgeneratePom=true

LOCAL_NATIVE_ALL_JAR="$HOME/.m2/repository/io/teknek/reckoning/native-all/$VERSION/native-all-$VERSION.jar"
if ! jar tf "$LOCAL_NATIVE_ALL_JAR" | grep -q 'META-INF/native/.*/libreckoning_tensor2\.'; then
    printf 'Installed native-all JAR does not contain libreckoning_tensor2: %s\n' "$LOCAL_NATIVE_ALL_JAR" >&2
    exit 1
fi

printf 'native-all JAR built from %s: %s\n' "$TAG" "$NATIVE_ALL_JAR"
printf 'Verified local native-all JAR: %s\n' "$LOCAL_NATIVE_ALL_JAR"
printf 'Explicit Maven toolchains file: %s\n' "$TOOLCHAINS"
printf 'The installed native-all JAR is discovered automatically by Reckoning %s.\n' "$VERSION"
