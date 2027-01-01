#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 ]]; then
    echo "Usage: $0 <extracted-package-directory>" >&2
    exit 2
fi

root=${1%/}
repo_root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
launcher_dir="$root/opt/andors-trail-content-studio/lib"
mapfile -d '' -t desktop_files < <(find "$launcher_dir" -maxdepth 1 -type f -name '*.desktop' -print0)
if [[ ${#desktop_files[@]} -ne 1 ]]; then
    echo "Expected one desktop launcher in $launcher_dir; found ${#desktop_files[@]}" >&2
    exit 1
fi

mapfile -t icons < <(sed -n 's/^Icon=//p' "${desktop_files[0]}")
if [[ ${#icons[@]} -ne 1 || ${icons[0]} != /opt/andors-trail-content-studio/lib/* || ${icons[0]} == *..* ]]; then
    echo "Desktop launcher has a missing or unexpected Icon path" >&2
    exit 1
fi

cmp "$repo_root/packaging/common/ATCS.png" "$root${icons[0]}"
echo "Desktop launcher references the ATCS icon."
