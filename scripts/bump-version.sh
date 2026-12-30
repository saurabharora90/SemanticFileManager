#!/usr/bin/env bash
set -euo pipefail

usage() {
  echo "Usage: $0 [--dry-run] <patch|minor|major> [version-properties-file]" >&2
  exit 1
}

DRY_RUN=false
while [[ $# -gt 0 ]]; do
  case "$1" in
    --dry-run)
      DRY_RUN=true
      shift
      ;;
    -h|--help)
      usage
      ;;
    --*)
      echo "Error: Unknown flag '$1'" >&2
      usage
      ;;
    *)
      break
      ;;
  esac
done

if [[ $# -lt 1 || $# -gt 2 ]]; then
  usage
fi

BUMP_TYPE="$1"
VERSION_FILE="${2:-version.properties}"

case "$BUMP_TYPE" in
  patch|minor|major)
    ;;
  *)
    echo "Error: Invalid bump type '$BUMP_TYPE' (expected patch, minor, or major)" >&2
    exit 1
    ;;
esac

if [[ ! -f "$VERSION_FILE" ]]; then
  echo "Error: Version file not found: $VERSION_FILE" >&2
  exit 1
fi

name_count="$(grep -c '^VERSION_NAME=' "$VERSION_FILE" || true)"
code_count="$(grep -c '^VERSION_CODE=' "$VERSION_FILE" || true)"

if [[ "$name_count" -ne 1 ]]; then
  echo "Error: Expected exactly 1 VERSION_NAME entry in $VERSION_FILE, found $name_count" >&2
  exit 1
fi

if [[ "$code_count" -ne 1 ]]; then
  echo "Error: Expected exactly 1 VERSION_CODE entry in $VERSION_FILE, found $code_count" >&2
  exit 1
fi

OLD_VERSION="$(grep '^VERSION_NAME=' "$VERSION_FILE" | cut -d'=' -f2-)"
OLD_CODE="$(grep '^VERSION_CODE=' "$VERSION_FILE" | cut -d'=' -f2-)"

if [[ ! "$OLD_VERSION" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
  echo "Error: Invalid VERSION_NAME '$OLD_VERSION' (expected MAJOR.MINOR.PATCH)" >&2
  exit 1
fi

MAJOR="${BASH_REMATCH[1]}"
MINOR="${BASH_REMATCH[2]}"
PATCH="${BASH_REMATCH[3]}"

if [[ ! "$OLD_CODE" =~ ^[1-9][0-9]*$ ]]; then
  echo "Error: Invalid VERSION_CODE '$OLD_CODE' (expected positive integer without leading zeros)" >&2
  exit 1
fi

NEW_MAJOR=$((10#$MAJOR))
NEW_MINOR=$((10#$MINOR))
NEW_PATCH=$((10#$PATCH))
NEW_CODE=$((10#$OLD_CODE + 1))

case "$BUMP_TYPE" in
  major)
    NEW_MAJOR=$((NEW_MAJOR + 1))
    NEW_MINOR=0
    NEW_PATCH=0
    ;;
  minor)
    NEW_MINOR=$((NEW_MINOR + 1))
    NEW_PATCH=0
    ;;
  patch)
    NEW_PATCH=$((NEW_PATCH + 1))
    ;;
esac

NEW_VERSION="${NEW_MAJOR}.${NEW_MINOR}.${NEW_PATCH}"

if [[ "$DRY_RUN" == false ]]; then
  tmp_file="$(mktemp "${VERSION_FILE}.XXXXXX")"
  trap 'rm -f "$tmp_file"' EXIT
  printf 'VERSION_NAME=%s\nVERSION_CODE=%s\n' "$NEW_VERSION" "$NEW_CODE" > "$tmp_file"
  mv "$tmp_file" "$VERSION_FILE"
  trap - EXIT
fi

printf 'PREVIOUS_VERSION=%s\n' "$OLD_VERSION"
printf 'PREVIOUS_CODE=%s\n' "$OLD_CODE"
printf 'VERSION_NAME=%s\n' "$NEW_VERSION"
printf 'VERSION_CODE=%s\n' "$NEW_CODE"
