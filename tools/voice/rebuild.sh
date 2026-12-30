#!/usr/bin/env bash
# SPDX-License-Identifier: MPL-2.0
# Optional independent reproducibility check. The ordinary build uses the checked-in image.
set -euo pipefail
cd "$(dirname "$0")"
zig="${ZIG:-zig}"
test "$("$zig" version)" = "0.13.0"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
commit=cdf196b1e9de2f8ff1003328ebf9a4316477429d
curl -fsSL --retry 3 "https://codeload.github.com/xiph/rnnoise/tar.gz/$commit" -o "$work/source.tgz"
echo "a6f3bd89c5c12546d049bcdcf6d1b58c301fd9c811e760f3087b036a93501d98  $work/source.tgz" | sha256sum -c -
tar xzf "$work/source.tgz" -C "$work"
src="$work/rnnoise-$commit/src"
echo "f0cdb52b30501aab489f90fedbc7a023c719d91b337db2da7f26fc3036556b95  $src/rnn_data.c" | sha256sum -c -
"$zig" cc -target wasm32-wasi -O3 -Wl,--strip-all -Wl,--export=init -Wl,--export=process \
  -mexec-model=reactor -I"$src/../include" rn.c "$src"/{denoise,kiss_fft,pitch,celt_lpc,rnn,rnn_data}.c -o "$work/post.bin"
base64 -d rn.wasm.b64 | cmp - "$work/post.bin"
sha256sum "$work/post.bin"
