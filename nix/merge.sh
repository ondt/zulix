# Merges a finished feature branch into main, bumps the version if the APK changes and runs the check.
# Usage: merge <minor|patch> <branch>. Run from the main checkout, on main, with a clean tree. The branch must already be
# rebased onto main. Its worktree in .worktrees/<branch>, if any, and the branch are removed at the end.
#
# The version goes up only when the branch changes what the APK is built from. That is whatever the
# release APK's derivation (nix/apk.nix) depends on: its source fileset (app/src/main, core/src/main,
# licenses/, NOTICE, the Gradle files and gradle/), deps.json, the dev key and the toolchain from
# flake.nix and flake.lock. The commit it's told to show doesn't count (withoutCommit). Tests, tools, docs and
# other tooling leave it alone. Nix decides, by comparing the derivation before and after the merge; if either
# side fails to evaluate, it bumps. Licenses and NOTICE are in the APK too, but a branch that changes only those and docs
# doesn't make a new version.
# The caller picks the part: minor when the branch adds a feature (x.y.z -> x.(y+1).0), patch when it
# tweaks or fixes an existing one (x.y.z -> x.y.(z+1)). The script never guesses.
# A new version that passes the check gets the tag v<version>. sign-and-push.sh signs and pushes it later.
set -euo pipefail

usage() {
  echo "Usage: nix run .#merge -- <minor|patch> <branch>" >&2
  echo "  minor: the branch adds a feature. patch: it tweaks or fixes an existing one." >&2
  exit 1
}
[ $# -eq 2 ] || usage
part=$1
branch=$2
case $part in minor | patch) ;; *) usage ;; esac
root=$(git rev-parse --show-toplevel 2>/dev/null) || {
  echo "Run this from inside the Zulix checkout." >&2
  exit 1
}
cd "$root"
# sign-and-push.sh takes the same lock, as it moves main too. Processes that outlive this script (Gradle's daemon,
# git's maintenance) must not keep it.
exec 9>>"$(git rev-parse --path-format=absolute --git-common-dir)/zulix-main.lock"
flock -n 9 || { echo "Another merge or sign-and-push is running." >&2; exit 1; }
git() { command git "$@" 9>&-; }

[ "$(git branch --show-current)" = main ] || { echo "Not on main." >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "main has uncommitted changes." >&2; exit 1; }
# Older revisions have no withoutCommit, and before the package was renamed to release they call it apk.
apk_drv() {
  nix eval --raw "$root#release.withoutCommit.drvPath" 2>/dev/null ||
    nix eval --raw "$root#release.drvPath" 2>/dev/null || nix eval --raw "$root#apk.drvPath" 2>/dev/null || echo unknown
}
before=$(apk_drv)
old=$(git rev-parse HEAD)
git merge --ff-only -q "$branch" || { echo "$branch is not rebased onto main." >&2; exit 1; }
after=$(apk_drv)

code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' app/build.gradle.kts)
name=$(sed -n 's/^ *versionName = "\([^"]*\)"$/\1/p' app/build.gradle.kts)
if [ "$before" = "$after" ] && [ "$before" != unknown ]; then
  new=$name
  echo "No app changes, version stays $name."
elif [ -z "$(git diff --name-only "$old" HEAD -- . ':!*.md' ':!docs' ':!licenses' ':!NOTICE')" ]; then
  new=$name
  echo "Only docs and licenses changed, version stays $name."
else
  IFS=. read -r major minor patch <<<"$name"
  if [ "$part" = minor ]; then
    new="$major.$((minor + 1)).0"
  else
    new="$major.$minor.$((patch + 1))"
  fi
  sed -i "s/versionCode = $code\$/versionCode = $((code + 1))/; s/versionName = \"$name\"\$/versionName = \"$new\"/" \
    app/build.gradle.kts
  git commit -q -m "Bump the version to $new" app/build.gradle.kts
  echo "The app changed, version bumped from $name to $new."
fi

bump=$(git rev-parse HEAD)

nix run "$root#check" 9>&-

if [ "$new" != "$name" ]; then
  GIT_COMMITTER_DATE=$(git log -1 --format=%cI "$bump") git tag -a -m "Zulix $new" "v$new" "$bump"
fi

if [ -d "$root/.worktrees/$branch" ]; then git worktree remove --force "$root/.worktrees/$branch"; fi
git branch -d "$branch"
echo "Merged $branch, version $new."
