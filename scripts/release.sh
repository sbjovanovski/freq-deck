#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# FreqDeck One-Command Release Script
# Usage:
#   ./scripts/release.sh <version> [release-notes] [--dry-run] [--skip-push] [--build-type=debug|release]
# Example:
#   ./scripts/release.sh 1.1.0 "MSI Afterburner HUD + GitHub APK Updater"
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

DRY_RUN=false
SKIP_PUSH=false
BUILD_TYPE="debug"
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
      echo "Example: ./scripts/release.sh 1.1.0 \"Added MSI HUD & Updater\""
      exit 0
      ;;
    *)
      POSITIONAL+=("$arg")
      ;;
  esac
done

if [[ ${#POSITIONAL[@]} -lt 1 ]]; then
  echo "Error: Version argument is required (e.g. 1.1.0)." >&2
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
  echo "Error: Invalid semantic version '$RAW_VERSION'. Expected format like 1.1.0 or 1.2.0-beta1." >&2
  exit 1
fi

if [[ "$BUILD_TYPE" != "debug" && "$BUILD_TYPE" != "release" ]]; then
  echo "Error: --build-type must be 'debug' or 'release'." >&2
  exit 1
fi

GRADLE_FILE="$ROOT_DIR/app/build.gradle.kts"
CURRENT_CODE=$(grep -E '^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*[0-9]+' "$GRADLE_FILE" | head -n 1 | sed -E 's/[^0-9]*([0-9]+).*/\1/')
CURRENT_NAME=$(grep -E '^[[:space:]]*versionName[[:space:]]*=' "$GRADLE_FILE" | head -n 1 | sed -E 's/.*"([^"]+)".*/\1/')

if [[ -z "$CURRENT_CODE" ]]; then
  echo "Error: Could not find versionCode in $GRADLE_FILE" >&2
  exit 1
fi

NEXT_CODE=$((CURRENT_CODE + 1))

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
echo " Version:      ${CURRENT_NAME} (code ${CURRENT_CODE}) -> ${VERSION} (code ${NEXT_CODE})"
echo " Git Tag:      ${TAG}"
echo " Build Type:   ${BUILD_TYPE}"
echo " Release Note: ${NOTES}"
echo " Dry Run:      ${DRY_RUN}"
echo " Skip Push:    ${SKIP_PUSH}"
echo "=================================================================="

if [[ "$DRY_RUN" == "true" ]]; then
  echo "[dry-run] Validation passed. No files modified, built, or pushed."
  exit 0
fi

# 1. Bump versionCode and versionName in app/build.gradle.kts (macOS & GNU sed compatible via perl)
perl -0777 -i -pe "s/versionCode\s*=\s*\d+/versionCode = ${NEXT_CODE}/; s/versionName\s*=\s*\"[^\"]+\"/versionName = \"${VERSION}\"/" "$GRADLE_FILE"

echo "[1/5] Updated app/build.gradle.kts -> versionCode=${NEXT_CODE}, versionName=\"${VERSION}\""

# 2. Run unit tests & build APK
echo "[2/5] Running unit tests and building ${BUILD_TYPE} APK..."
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
echo "[3/5] Packaged APK -> $OUT_APK"

# 3. Commit version bump & create annotated tag
echo "[4/5] Committing version bump and creating tag ${TAG}..."
git add "$GRADLE_FILE"
if ! git diff --cached --quiet; then
  git commit -m "Release ${TAG}"
fi
git tag -a "$TAG" -m "${NOTES}"

# 4. Push commit + tag and publish GitHub Release
if [[ "$SKIP_PUSH" == "true" ]]; then
  echo "[5/5] --skip-push set. Tag ${TAG} created locally; APK at $OUT_APK"
  exit 0
fi

BRANCH="$(git rev-parse --abbrev-ref HEAD)"
echo "[5/5] Pushing branch '${BRANCH}' and tag '${TAG}' to origin..."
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
  echo "    GitHub Actions (.github/workflows/release.yml) will automatically build & attach FreqDeck.apk"
  echo "    and list all PRs merged into main since the previous release."
  echo "    Monitor progress at: https://github.com/sbjovanovski/freq-deck/actions"
  echo "    Release page:        https://github.com/sbjovanovski/freq-deck/releases/tag/${TAG}"
  echo "    Local APK copy:      $OUT_APK"
fi
