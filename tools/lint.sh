#!/bin/sh
# Petrichor quality gate: runs ktlint and detekt over all Kotlin sources and exits
# non-zero on violations. Called by the ./kotlin wrapper before build/test/check;
# can also be run directly:
#
#   tools/lint.sh <project-root>          check mode (fails on violations)
#   tools/lint.sh <project-root> format   additionally auto-fixes ktlint violations
#
# The pinned, self-contained CLI jars are downloaded once into build/lint-tools/
# (checksum-verified), so each tool runs isolated and no project dependency is needed.
# Versions follow the recommendations on https://kotlinlang.org/docs/jvm-code-analysis.html
# at implementation time (ktlint 2.0.0, detekt 2.0.0-alpha.7).

set -e -u

root="${1:?usage: lint.sh <project-root> [format]}"
mode="${2:-check}"
root="$(cd "$root" && pwd)"

# ktlint 2.x moved to the io.github.ktlint.core group; 2.0.0 embeds a Kotlin
# compiler new enough to parse Kotlin 2.5 syntax (name-based destructuring).
# Central publishes no .sha256 for this artifact, so the hash below is the
# sha256 of the jar downloaded over HTTPS from the URL.
KTLINT_VERSION="2.0.0"
KTLINT_JAR="ktlint-cli-${KTLINT_VERSION}-all.jar"
KTLINT_SHA256="e1c8a7ca9432485887e9f788e272a949f08b3a0c26fb5f3cef49697cb46e4b1f"
KTLINT_URL="https://repo1.maven.org/maven2/io/github/ktlint/core/ktlint-cli/${KTLINT_VERSION}/${KTLINT_JAR}"

# detekt 2.0.0-alpha.7 embeds a Kotlin compiler new enough to parse Kotlin 2.5 syntax
# (name-based destructuring). 2.0.0 is alpha-only: it is published on GitHub releases,
# not Maven Central, so the hash below is the sha256 of the jar downloaded over HTTPS
# from the release asset URL.
DETEKT_VERSION="2.0.0-alpha.7"
DETEKT_JAR="detekt-cli-${DETEKT_VERSION}-all.jar"
DETEKT_SHA256="c28467b0cfb164007dbc8427f5246fc557b5c84e6e99b20a9831503144580ac6"
DETEKT_URL="https://github.com/detekt/detekt/releases/download/v${DETEKT_VERSION}/${DETEKT_JAR}"

# Jetpack Compose rules marketplace plugin (https://github.com/mrmans0n/compose-rules),
# built against detekt-core 2.0.0-alpha.7 -- the same version as the CLI above. The
# uber jar is a GitHub release asset, so the hash below is the sha256 of the jar
# downloaded over HTTPS from the release asset URL.
COMPOSE_RULES_VERSION="0.6.10"
COMPOSE_RULES_JAR="detekt-compose-${COMPOSE_RULES_VERSION}-all.jar"
COMPOSE_RULES_SHA256="67cb180da6bb4e096ed2686760c8311b0a6828f865efa35bfe47970816351f83"
COMPOSE_RULES_URL="https://github.com/mrmans0n/compose-rules/releases/download/v${COMPOSE_RULES_VERSION}/${COMPOSE_RULES_JAR}"

tools_dir="$root/build/lint-tools"
mkdir -p "$tools_dir"

download_jar() {
  jar="$1"; url="$2"; sha="$3"
  target="$tools_dir/$jar"
  if [ -f "$target" ] && [ "$(sha256sum "$target" | cut -d' ' -f1)" = "$sha" ]; then
    return 0
  fi
  tmp="$tools_dir/$jar.tmp"
  echo "lint: downloading $jar..."
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL --retry 5 --connect-timeout 30 --output "$tmp" "$url"
  else
    wget -q --tries=5 --connect-timeout=30 -O "$tmp" "$url"
  fi
  if [ "$(sha256sum "$tmp" | cut -d' ' -f1)" != "$sha" ]; then
    rm -f "$tmp"
    echo "lint: checksum mismatch for $jar" >&2
    exit 1
  fi
  mv "$tmp" "$target"
}

download_jar "$KTLINT_JAR" "$KTLINT_URL" "$KTLINT_SHA256"
download_jar "$DETEKT_JAR" "$DETEKT_URL" "$DETEKT_SHA256"
download_jar "$COMPOSE_RULES_JAR" "$COMPOSE_RULES_URL" "$COMPOSE_RULES_SHA256"

java_bin="${JAVA_HOME:+$JAVA_HOME/bin/java}"
if [ ! -x "$java_bin" ]; then java_bin="$(command -v java)"; fi

cd "$root"

# Collect source sets: <module>/src, <module>/test and their platform-suffixed variants.
set --
detekt_inputs=""
for module in shared androidApp desktopApp iosApp webApp; do
  [ -d "$module" ] || continue
  for sub in "$module"/src "$module"/test "$module"/src@* "$module"/test@*; do
    [ -d "$sub" ] || continue
    set -- "$@" "$sub/**/*.kt"
    # detekt 2.x separates multiple --input paths with ':' on *nix (1.x used ',').
    detekt_inputs="${detekt_inputs:+$detekt_inputs:}$sub"
  done
done

status=0

format_flag=""
if [ "$mode" = "format" ]; then
  format_flag="--format"
fi

echo "=== ktlint ${KTLINT_VERSION} ==="
# shellcheck disable=SC2086
if ! "$java_bin" -jar "$tools_dir/$KTLINT_JAR" $format_flag "$@"; then
  status=1
fi

echo "=== detekt ${DETEKT_VERSION} (plugins: compose-rules ${COMPOSE_RULES_VERSION}) ==="
# shellcheck disable=SC2086
if ! "$java_bin" -jar "$tools_dir/$DETEKT_JAR" --config detekt.yml --plugins "$tools_dir/$COMPOSE_RULES_JAR" --input "$detekt_inputs"; then
  status=1
fi

if [ "$status" -ne 0 ]; then
  echo "lint: ktlint/detekt violations found (see above)." >&2
  exit 1
fi
echo "lint: all checks passed"
