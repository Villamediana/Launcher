#!/usr/bin/env bash
# Cuts a new Launcher release end-to-end.
#
# Bumps versionCode / versionName in app/build.gradle.kts, runs the unit tests
# and lint, builds the signed APK and checks it, commits the bump, pushes main,
# and publishes a GitHub Release (tag vX.Y.Z) with Launcher-X.Y.Z.apk attached.
#
# Nothing is committed unless the tests pass and the APK is signed with the
# release key; until then any failure puts the version back as it was.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

REPO="Villamediana/Launcher"
PACKAGE="com.villamediana.launcher"
# The certificate every published APK carries. Another key would build fine and
# then refuse to install over the app people already have.
CERT_SHA256="68a86c56f9e90920eed0420fe2524dcd703a759d2874f90b71484ad1e5a3c0da"
GRADLE_FILE="app/build.gradle.kts"
APK_OUT="app/build/outputs/apk/release/app-release.apk"

usage() {
    cat <<EOF
Usage: $(basename "$0") [options] "release notes"

Options:
  --patch        Bump the patch number (default). 1.6.7 -> 1.6.8
  --minor        Bump the minor number.           1.6.7 -> 1.7.0
  --major        Bump the major number.           1.6.7 -> 2.0.0
  --no-push      Build and commit locally; publish nothing.
  --skip-tests   Skip the unit tests and lint, when they have just run.
  -h, --help     Show this help.

The notes become the text of the GitHub Release and may span several lines.
EOF
}

die() { echo "Error: $*" >&2; exit 1; }

# --------------------------------------------------------------------- args --
BUMP="patch" PUSH=1 SKIP_TESTS=0 NOTES=""
while (( $# )); do
    case "$1" in
        --patch|--minor|--major) BUMP="${1#--}" ;;
        --no-push) PUSH=0 ;;
        --skip-tests) SKIP_TESTS=1 ;;
        -h|--help) usage; exit 0 ;;
        --*) usage >&2; die "unknown option: $1" ;;
        *) [[ -z "$NOTES" ]] || die "release notes must be one quoted string"; NOTES="$1" ;;
    esac
    shift
done
[[ -n "$NOTES" ]] || { usage >&2; die "release notes are required"; }

# ---------------------------------------------------------------- toolchain --
[[ -x "${JAVA_HOME:-}/bin/java" ]] || export JAVA_HOME="$HOME/jdk-21"
[[ -x "$JAVA_HOME/bin/java" ]] || die "Java not found; set JAVA_HOME to a JDK 17 or newer"
[[ -d "${ANDROID_HOME:-}/platforms/android-36" ]] || export ANDROID_HOME="$HOME/android-sdk"
[[ -d "$ANDROID_HOME/platforms/android-36" ]] || die "Android SDK 36 not found; set ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$PATH"
BUILD_TOOLS=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
[[ -x "$BUILD_TOOLS/apksigner" && -x "$BUILD_TOOLS/aapt" ]] || die "apksigner/aapt not found in the Android SDK"

# ---------------------------------------------------------------- pre-check --
[[ -f keystore.properties ]] || die "keystore.properties is missing; the APK would come out unsigned"
[[ "$(git branch --show-current)" == "main" ]] || die "releases are cut from main"
if [[ -n "$(git status --porcelain)" ]]; then
    git status --short >&2
    die "commit or stash these changes first"
fi

CODE=$(sed -nE 's/^ *versionCode = ([0-9]+)$/\1/p' "$GRADLE_FILE")
NAME=$(sed -nE 's/^ *versionName = "([0-9]+\.[0-9]+\.[0-9]+)"$/\1/p' "$GRADLE_FILE")
[[ -n "$CODE" && -n "$NAME" ]] || die "could not read versionCode/versionName from $GRADLE_FILE"

IFS=. read -r MAJ MIN PAT <<< "$NAME"
case "$BUMP" in
    patch) NEW_NAME="$MAJ.$MIN.$((PAT + 1))" ;;
    minor) NEW_NAME="$MAJ.$((MIN + 1)).0" ;;
    major) NEW_NAME="$((MAJ + 1)).0.0" ;;
esac
NEW_CODE=$((CODE + 1))
TAG="v$NEW_NAME"

if (( PUSH )); then
    command -v gh >/dev/null || export PATH="$HOME/.local/bin:$PATH"
    gh auth status >/dev/null 2>&1 || die "GitHub CLI is not signed in; run: gh auth login"
    git fetch --quiet --tags origin main
    git merge-base --is-ancestor origin/main HEAD || die "origin/main has commits this copy does not; pull first"
fi
! git rev-parse --quiet --verify "refs/tags/$TAG" >/dev/null || die "tag $TAG already exists"

echo ">> $NAME ($CODE) -> $NEW_NAME ($NEW_CODE)"

# ------------------------------------------------------- bump, test, build ---
trap 'git checkout --quiet -- "$GRADLE_FILE"; echo "Release stopped; version put back to $NAME." >&2' EXIT
sed -i -E "s/^( *versionCode = )$CODE\$/\1$NEW_CODE/; s/^( *versionName = )\"$NAME\"\$/\1\"$NEW_NAME\"/" "$GRADLE_FILE"

if (( ! SKIP_TESTS )); then
    echo ">> Unit tests and lint"
    ./gradlew :app:testDebugUnitTest :app:lintDebug
fi

echo ">> Release APK"
# So an APK left by an older build can never pass for this one.
rm -f "$APK_OUT"
./gradlew :app:assembleRelease
[[ -f "$APK_OUT" ]] || die "no signed APK at $APK_OUT"

CERTS=$("$BUILD_TOOLS/apksigner" verify --print-certs "$APK_OUT")
grep -q "SHA-256 digest: $CERT_SHA256" <<< "$CERTS" || die "the APK is not signed with the release key"
BADGING=$("$BUILD_TOOLS/aapt" dump badging "$APK_OUT")
[[ "$BADGING" == "package: name='$PACKAGE' versionCode='$NEW_CODE' versionName='$NEW_NAME'"* ]] \
    || die "the APK is not $PACKAGE $NEW_NAME ($NEW_CODE)"

mkdir -p dist
APK="dist/Launcher-$NEW_NAME.apk"
cp "$APK_OUT" "$APK"

# ------------------------------------------------------- commit and publish --
git commit --quiet -m "Release $NEW_NAME (build $NEW_CODE)" -m "$NOTES" -- "$GRADLE_FILE"
trap - EXIT
echo ">> $APK · sha256 $(sha256sum "$APK" | cut -d' ' -f1)"

if (( ! PUSH )); then
    echo "Release $NEW_NAME committed locally; nothing was published."
    exit 0
fi

git push --quiet origin main
if ! gh release create "$TAG" "$APK" -R "$REPO" --target "$(git rev-parse HEAD)" --title "$NEW_NAME" --notes "$NOTES"; then
    echo "The source is pushed but the release was not created. To finish:" >&2
    printf '  gh release create %q %q -R %q --target %q --title %q --notes %q\n' \
        "$TAG" "$APK" "$REPO" "$(git rev-parse HEAD)" "$NEW_NAME" "$NOTES" >&2
    exit 1
fi
echo "Release $NEW_NAME published."
