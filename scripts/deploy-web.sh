#!/usr/bin/env bash
# Usage: bash scripts/deploy-web.sh companion [commit]
# Publishes only committed web/ files. Requires the Caddy root to be .../current.
set -euo pipefail

target=${1:?Usage: deploy-web.sh SSH_TARGET [commit]}
commit=$(git rev-parse --verify "${2:-HEAD}^{commit}")
git cat-file -e "$commit:web/index.html"

# Pass the remote program as an argument so stdin is available for the archive.
remote=$(cat <<'REMOTE'
set -euo pipefail
commit=$1
[[ "$commit" =~ ^[0-9a-f]{40}$ ]]
base=/srv/companion-site-mirror
releases="$base/releases"
mkdir -p "$releases"

# Also serialize manual deployments against GitHub Actions.
exec 9>"$base/.deploy.lock"
flock -w 120 9
previous=$(readlink -f "$base/current")
[[ -L "$base/current" && -f "$previous/index.html" ]] || {
    echo 'Missing initial current symlink; see CI_CD.md' >&2
    exit 1
}

stage=$(mktemp -d "$releases/.incoming.XXXXXXXX")
release="$releases/$commit-${stage##*.}"
link="$base/.current-next.$$"
switched=0
complete=0
swap_current() {
    rm -f -- "$link"
    ln -s -- "$1" "$link"
    mv -Tf -- "$link" "$base/current"
}
cleanup() {
    local status=$?
    trap - EXIT
    if (( switched && ! complete )); then
        echo "Deployment failed; restoring $previous" >&2
        swap_current "$previous" || status=1
    fi
    rm -f -- "$link"
    rm -rf -- "$stage"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

tar -xzf - --no-same-owner --no-same-permissions -C "$stage"
# Keep the site's essential routes available on every deployment.
files=(index.html metrics.html privacy.html changelog/index.html app-demo/index.html map/index.html)
paths=(/ /metrics.html /privacy.html /changelog/ /app-demo/ /map/)
for file in "${files[@]}"; do
    test -s "$stage/$file"
done
chmod -R a+rX "$stage"
chmod 755 "$stage"
mv -T -- "$stage" "$release"

# Atomic symlink replacement: requests see either the previous or new release.
switched=1
swap_current "$release"

# Verify real HTTPS requests through Caddy, including exact content. If any
# request fails, cleanup restores the previous release before exiting.
for i in "${!files[@]}"; do
    curl -fsS --noproxy '*' --max-time 15 \
        --resolve companion-app.ru:443:127.0.0.1 \
        "https://companion-app.ru${paths[$i]}" | cmp - "$release/${files[$i]}"
    echo "Verified ${paths[$i]}"
done
complete=1
echo "Published $commit -> $release"

# Retain five recent releases plus the previous release if it is older.
# The original pre-migration mirror is outside releases/ and is never pruned.
mapfile -t old < <(find "$releases" -mindepth 1 -maxdepth 1 -type d \
    -name '[0-9a-f]*-*' -printf '%T@ %p\n' | sort -nr | cut -d' ' -f2-)
for ((i=5; i<${#old[@]}; i++)); do
    [[ "${old[$i]}" != "$previous" && "${old[$i]}" != "$release" ]] || continue
    rm -rf -- "${old[$i]}" || echo "Warning: could not prune ${old[$i]}" >&2
done
REMOTE
)

git archive --format=tar.gz "$commit:web" | \
    ssh -o BatchMode=yes -o ConnectTimeout=15 -o ServerAliveInterval=10 -o ServerAliveCountMax=3 \
        "$target" "bash -c $(printf '%q' "$remote") -- $commit"
