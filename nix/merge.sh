# Merges a finished feature branch into main, bumps the version and runs the check.
# Usage: merge <branch>. Run from the main checkout, on main, with a clean tree. The branch must already be
# rebased onto main. Its worktree in .worktrees/<branch>, if any, and the branch are removed at the end.
set -euo pipefail

if [ $# -ne 1 ]; then
  echo "Usage: nix run .#merge -- <branch>" >&2
  exit 1
fi
branch=$1
root=$(git rev-parse --show-toplevel 2>/dev/null) || {
  echo "Run this from inside the Zulix checkout." >&2
  exit 1
}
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

if [ -d "$root/.worktrees/$branch" ]; then git worktree remove --force "$root/.worktrees/$branch"; fi
git branch -d "$branch"
echo "Merged $branch as $new."
