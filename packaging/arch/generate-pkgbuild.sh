#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 2 || ! $1 =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]]; then
    printf 'Usage: %s MAJOR.MINOR.PATCH /path/to/AniBeaver-linux-x86_64.tar.gz\n' "$0" >&2
    exit 2
fi

archive=$2
if [[ ! -f "$archive" || ! -s "$archive" ]]; then
    printf 'Missing or empty release archive: %s\n' "$archive" >&2
    exit 2
fi

# Hash via stdin so escaped filenames cannot affect the digest field.
digest=$(sha256sum < "$archive")
digest=${digest%% *}
script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
sed -e "s/@PKGVER@/$1/g" -e "s/@SHA256@/$digest/g" "$script_dir/PKGBUILD.in"
