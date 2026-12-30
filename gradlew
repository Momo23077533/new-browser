#!/usr/bin/env bash
# Ribat's text-only Linux bootstrap. Verify the official distribution before use.
set -euo pipefail
version=9.6.0
digest=bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01
base="${GRADLE_USER_HOME:-$HOME/.gradle}/ribat"
bin="$base/gradle-$version/bin/gradle"
if [[ ! -x "$bin" ]]; then
    mkdir -p "$base"
    tmp=$(mktemp -d "$base/download.XXXXXXXX")
    trap 'rm -rf -- "$tmp"' EXIT
    curl -fsSL --retry 3 "https://services.gradle.org/distributions/gradle-$version-bin.zip" -o "$tmp/dist.zip"
    echo "$digest  $tmp/dist.zip" | sha256sum -c -
    unzip -q "$tmp/dist.zip" -d "$tmp"
    mv -T "$tmp/gradle-$version" "$base/gradle-$version" || test -x "$bin"
    rm -rf -- "$tmp"
    trap - EXIT
fi
exec "$bin" "$@"
