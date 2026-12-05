#!/usr/bin/env bash
set -eu

# Builds Reckoning native code from the release matching the community client
# and copies the resulting libraries into a predictable local folder.

ROOT_DIR=$(git -C "$(dirname "$0")/.." rev-parse --show-toplevel)
RECKONING_SOURCE=${RECKONING_SOURCE:-"$ROOT_DIR/../del2"}
WORKTREE=${RECKONING_NATIVE_WORKTREE:-/tmp/reckoning-native-0.0.17}
TOOLCHAINS=${RECKONING_TOOLCHAINS:-/tmp/reckoning-native-toolchains.xml}
TAG=v0.0.17

if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    JAVA17_HOME=${JAVA17_HOME:-$(/usr/libexec/java_home -v 17 2>/dev/null || true)}
    JAVA25_HOME=${JAVA25_HOME:-$(/usr/libexec/java_home -v 25 2>/dev/null || true)}
else
    JAVA17_HOME=${JAVA17_HOME:-${JAVA_HOME_17:-}}
    JAVA25_HOME=${JAVA25_HOME:-${JAVA_HOME_25:-${JAVA_HOME:-}}}
fi

if [ -z "$JAVA17_HOME" ] || [ ! -d "$JAVA17_HOME" ]; then
    printf 'Java 17 home not found. Set JAVA17_HOME.\n' >&2
    exit 1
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
    '    <provides><version>17</version></provides>' \
    "    <configuration><jdkHome>$JAVA17_HOME</jdkHome></configuration>" \
    '  </toolchain>' \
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

case "$(uname -s)-$(uname -m)" in
    Linux-aarch64|Linux-arm64) CLASSIFIER=linux-aarch_64 ;;
    Linux-x86_64|Linux-amd64) CLASSIFIER=linux-x86_64 ;;
    Darwin-arm64) CLASSIFIER=osx-aarch_64 ;;
    Darwin-x86_64) CLASSIFIER=osx-x86_64 ;;
    *)
        printf 'Unsupported native platform: %s-%s\n' "$(uname -s)" "$(uname -m)" >&2
        exit 1
        ;;
esac

export MAVEN_OPTS="${MAVEN_OPTS:-} -XX:TieredStopAtLevel=1"

mvn -q -t "$TOOLCHAINS" -f "$WORKTREE/pom.xml" -pl native -am -DskipTests package

NATIVE_DIR="$WORKTREE/native/target/native-lib-only/$CLASSIFIER"
if [ ! -d "$NATIVE_DIR" ]; then
    printf 'Native library directory was not created: %s\n' "$NATIVE_DIR" >&2
    exit 1
fi

OUTPUT_DIR=${RECKONING_NATIVE_OUTPUT:-"$ROOT_DIR/target/reckoning-native/$TAG/$CLASSIFIER"}
mkdir -p "$OUTPUT_DIR"
cp -a "$NATIVE_DIR"/. "$OUTPUT_DIR"/
NATIVE_JAR=""
for candidate in "$WORKTREE"/native/target/native-0.0.17-*.jar; do
    if [ -f "$candidate" ] && jar tf "$candidate" | grep -q 'META-INF/native/lib/libreckoning_tensor2\.'; then
        NATIVE_JAR="$candidate"
        break
    fi
done
if [ -z "$NATIVE_JAR" ]; then
    printf 'No native classifier JAR containing libreckoning_tensor2 was created.\n' >&2
    printf 'Inspect: %s/native/target\n' "$WORKTREE" >&2
    exit 1
fi

# The runtime discovers native files as META-INF/native resources in the JAR,
# not from java.library.path. Install this local test-only replacement for the
# published native JAR; the community source and PR artifacts are unchanged.
mvn -q org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file \
    -Dfile="$NATIVE_JAR" \
    -DgroupId=io.teknek.reckoning \
    -DartifactId=native \
    -Dversion=0.0.17 \
    -Dpackaging=jar \
    -DgeneratePom=false

LOCAL_NATIVE_JAR="$HOME/.m2/repository/io/teknek/reckoning/native/0.0.17/native-0.0.17.jar"
if ! jar tf "$LOCAL_NATIVE_JAR" | grep -q 'META-INF/native/lib/libreckoning_tensor2\.'; then
    printf 'Installed native JAR does not contain libreckoning_tensor2: %s\n' "$LOCAL_NATIVE_JAR" >&2
    exit 1
fi

printf 'Native libraries copied to: %s\n' "$OUTPUT_DIR"
printf 'Native classifier JAR installed for local tests: %s\n' "$NATIVE_JAR"
printf 'Verified runtime JAR: %s\n' "$LOCAL_NATIVE_JAR"
printf 'Explicit Maven toolchains file: %s\n' "$TOOLCHAINS"
printf 'The installed native JAR is discovered automatically by Reckoning 0.0.17.\n'
