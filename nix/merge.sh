# Merges a finished feature branch into main, bumps the version, runs the check and builds the signed APK.
# Usage: merge <branch>. Run from the main checkout, on main, with a clean tree. The branch must already be
# rebased onto main. Its worktree in .worktrees/<branch>, if any, and the branch are removed at the end.
set -euo pipefail

branch=$1
root=${ZULIX_ROOT:?}
here=${ZULIX_NIX:?}
cd "$root"
[ "$(git branch --show-current)" = main ] || { echo "Not on main." >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "main has uncommitted changes." >&2; exit 1; }
git merge --ff-only -q "$branch" || { echo "$branch is not rebased onto main." >&2; exit 1; }

code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' app/build.gradle.kts)
name=$(sed -n 's/^ *versionName = "\([^"]*\)"$/\1/p' app/build.gradle.kts)
new="${name%.*}.$((${name##*.} + 1))"
sed -i "s/versionCode = $code\$/versionCode = $((code + 1))/; s/versionName = \"$name\"\$/versionName = \"$new\"/" \
  app/build.gradle.kts
git commit -q -m "Bump the version to $new" app/build.gradle.kts

nix run "$root#check"
unsigned=$(nix build "$root#apk-unsigned" --no-link --print-out-paths)/zulix-unsigned.apk
bash "$here/sign.sh" "$unsigned" "$root/out/zulix-$new.apk"

if [ -d "$root/.worktrees/$branch" ]; then git worktree remove --force "$root/.worktrees/$branch"; fi
git branch -d "$branch"
echo "Merged $branch as $new."
