#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# FreqDeck One-Command Release Script
# Usage:
#   ./scripts/release.sh <version> [release-notes] [--dry-run] [--skip-push] [--build-type=debug|release]
# Example:
#   ./scripts/release.sh 0.1.4 "Default Lock Sysfs Nodes + Signed Releases"
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

DRY_RUN=false
SKIP_PUSH=false
BUILD_TYPE=""
POSITIONAL=()

for arg in "$@"; do
  case "$arg" in
    --dry-run)
      DRY_RUN=true
      ;;
    --skip-push)
      SKIP_PUSH=true
      ;;
    --build-type=*)
      BUILD_TYPE="${arg#*=}"
      ;;
    -h|--help)
      echo "Usage: ./scripts/release.sh <version> [release-notes] [--dry-run] [--skip-push] [--build-type=debug|release]"
      echo "Example: ./scripts/release.sh 0.1.4 \"Added persistent signing & auto versioning\""
      exit 0
      ;;
    *)
      POSITIONAL+=("$arg")
      ;;
  esac
done

if [[ ${#POSITIONAL[@]} -lt 1 ]]; then
  echo "Error: Version argument is required (e.g. 0.1.4)." >&2
  echo "Usage: ./scripts/release.sh <version> [release-notes] [--dry-run] [--skip-push] [--build-type=debug|release]" >&2
  exit 1
fi

RAW_VERSION="${POSITIONAL[0]}"
VERSION="${RAW_VERSION#v}"
VERSION="${VERSION#V}"
TAG="v${VERSION}"
CUSTOM_NOTES="${POSITIONAL[1]:-}"
NOTES="${CUSTOM_NOTES:-Release ${TAG}}"

if [[ ! "$VERSION" =~ ^[0-9]+\.[0-9]+(\.[0-9]+)?(-[a-zA-Z0-9._-]+)?$ ]]; then
  echo "Error: Invalid semantic version '$RAW_VERSION'. Expected format like 0.1.4 or 1.2.0-beta1." >&2
  exit 1
fi

# Auto-select release build when persistent signing is configured locally
if [[ -z "$BUILD_TYPE" ]]; then
  if [[ -f "$ROOT_DIR/keystore.properties" || -n "${SIGNING_STORE_FILE:-}" ]]; then
    BUILD_TYPE="release"
  else
    BUILD_TYPE="debug"
  fi
fi

if [[ "$BUILD_TYPE" != "debug" && "$BUILD_TYPE" != "release" ]]; then
  echo "Error: --build-type must be 'debug' or 'release'." >&2
  exit 1
fi

# Compute derived Android versionCode (major*10000 + minor*100 + patch) matching app/build.gradle.kts
CLEAN_VER="${VERSION%%-*}"
IFS='.' read -r V_MAJOR V_MINOR V_PATCH <<< "$CLEAN_VER"
DERIVED_CODE=$(( ${V_MAJOR:-0} * 10000 + ${V_MINOR:-0} * 100 + ${V_PATCH:-0} ))
if [[ "$DERIVED_CODE" -lt 1 ]]; then DERIVED_CODE=1; fi

if git rev-parse "$TAG" >/dev/null 2>&1; then
  echo "Error: Git tag '$TAG' already exists locally." >&2
  exit 1
fi

if git ls-remote --tags origin "refs/tags/$TAG" | grep -q "$TAG"; then
  echo "Error: Git tag '$TAG' already exists on origin." >&2
  exit 1
fi

echo "=================================================================="
echo " FreqDeck Release Plan"
echo "=================================================================="
echo " Git Tag:      ${TAG}"
echo " Version Name: ${VERSION} (auto-derived versionCode=${DERIVED_CODE})"
echo " Build Type:   ${BUILD_TYPE}"
echo " Release Note: ${NOTES}"
echo " Dry Run:      ${DRY_RUN}"
echo " Skip Push:    ${SKIP_PUSH}"
echo "=================================================================="

if [[ "$DRY_RUN" == "true" ]]; then
  echo "[dry-run] Validation passed. No files modified, built, or pushed."
  exit 0
fi

# 1. Run unit tests & build APK with tag-derived versionName/versionCode/APP_GIT_TAG
echo "[1/4] Running unit tests and building ${BUILD_TYPE} APK for ${TAG}..."
if [[ "$BUILD_TYPE" == "release" ]]; then
  ./gradlew :app:testDebugUnitTest :app:assembleRelease -PappGitTag="${TAG}"
  SRC_APK="$ROOT_DIR/app/build/outputs/freqdeck/release/FreqDeck.apk"
else
  ./gradlew :app:testDebugUnitTest :app:assembleDebug -PappGitTag="${TAG}"
  SRC_APK="$ROOT_DIR/app/build/outputs/freqdeck/debug/FreqDeck.apk"
fi

if [[ ! -f "$SRC_APK" ]]; then
  echo "Error: Built APK not found at $SRC_APK" >&2
  exit 1
fi

OUT_DIR="$ROOT_DIR/build/releases"
mkdir -p "$OUT_DIR"
OUT_APK="$OUT_DIR/FreqDeck.apk"
cp "$SRC_APK" "$OUT_APK"
echo "[2/4] Packaged APK -> $OUT_APK"

# 2. Create annotated tag
echo "[3/4] Creating tag ${TAG}..."
git tag -a "$TAG" -m "${NOTES}"

# 3. Push tag and publish GitHub Release
if [[ "$SKIP_PUSH" == "true" ]]; then
  echo "[4/4] --skip-push set. Tag ${TAG} created locally; APK at $OUT_APK"
  exit 0
fi

BRANCH="$(git rev-parse --abbrev-ref HEAD)"
echo "[4/4] Pushing branch '${BRANCH}' and tag '${TAG}' to origin..."
git push origin "$BRANCH"
git push origin "$TAG"

if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  echo "[+] Creating GitHub Release ${TAG} via gh CLI with auto-generated merged PR list..."
  if [[ -n "$CUSTOM_NOTES" ]]; then
    gh release create "$TAG" "$OUT_APK" \
      --title "FreqDeck ${TAG}" \
      --notes "${CUSTOM_NOTES}" \
      --generate-notes
  else
    gh release create "$TAG" "$OUT_APK" \
      --title "FreqDeck ${TAG}" \
      --generate-notes
  fi
  echo "[✓] GitHub Release published: https://github.com/sbjovanovski/freq-deck/releases/tag/${TAG}"
else
  echo "[✓] Tag ${TAG} pushed to origin!"
  echo "    GitHub Actions (.github/workflows/release.yml) will automatically build & attach signed FreqDeck.apk"
  echo "    and list all PRs merged into main since the previous release."
  echo "    Monitor progress at: https://github.com/sbjovanovski/freq-deck/actions"
  echo "    Release page:        https://github.com/sbjovanovski/freq-deck/releases/tag/${TAG}"
  echo "    Local APK copy:      $OUT_APK"
fi
