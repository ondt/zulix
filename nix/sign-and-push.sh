# Signs what isn't signed yet on main, tags every version and pushes both.
# Usage: sign-and-push [--dry-run]. Run from the main checkout, on main, with a clean tree.
#
# Commits after origin/main without a signature are made anew with one, and so is everything after them. Contents,
# authors, committers, messages and dates stay; only the hashes change. It's a rebase that never touches the files or
# any other branch: it writes commit objects, compares them with the old ones and then moves main in one step.
# A version's tag belongs on the commit that changed versionName and carries that commit's date.
#
# Stopping is safe at any point. The commits signed so far are listed in <git dir>/sign-and-push/signed until main
# moves, and the next run takes them from there. Signed tags are recognized by themselves.
set -euo pipefail

fail() {
  echo "$1" >&2
  exit 1
}

dry_run=
case $# in
  0) ;;
  1) [ "$1" = --dry-run ] && dry_run=yes ;;
esac
if [ $# -gt 1 ] || { [ $# = 1 ] && [ -z "$dry_run" ]; }; then
  fail "Usage: nix run .#sign-and-push [-- --dry-run]"
fi

root=$(git rev-parse --show-toplevel 2>/dev/null) || fail "Run this from inside the Zulix checkout."
cd "$root"
common=$(git rev-parse --path-format=absolute --git-common-dir)

# merge.sh takes the same lock. A lock on a file also works between a sandbox and its host, unlike a process id.
exec 9>>"$common/zulix-main.lock"
flock -n 9 || fail "A merge or another sign-and-push is running. Try again when it's done."
# Processes that outlive the command (gpg-agent, a shared ssh connection) must not keep the lock.
# log.showSignature would mix gpg's output into what's read below.
git() { command git -c log.showSignature=false "$@" 9>&-; }

[ "$(git branch --show-current)" = main ] || fail "Not on main."
[ -z "$(git status --porcelain)" ] || fail "main has uncommitted changes."

# git signs with the user's own gpg or ssh-keygen, which has to match a running agent.
key=$(git config user.signingKey || true)
format=$(git config gpg.format || echo openpgp)
if [ -z "$key" ] && { [ "$format" != ssh ] || ! git config gpg.ssh.defaultKeyCommand >/dev/null; }; then
  fail "git has no signing key: set user.signingKey."
fi
if [ "$format" = openpgp ]; then
  gpg=$(git config gpg.openpgp.program || git config gpg.program || echo gpg)
  "$gpg" --list-secret-keys "$key" >/dev/null 2>&1 9>&- || fail "gpg has no secret key $key, which git is set to sign with."
  # Where gpg asks for a passphrase when there is no graphical prompt.
  if [ -t 0 ]; then GPG_TTY=$(tty) && export GPG_TTY; fi
fi

git fetch -q --no-tags origin +refs/heads/main:refs/remotes/origin/main ||
  fail "Fetching origin's main failed. Nothing changed."
remote_tags=$(git ls-remote --refs --tags origin 'v*') || fail "Reading origin's tags failed. Nothing changed."
base=$(git rev-parse refs/remotes/origin/main)
old=$(git rev-parse refs/heads/main)
git merge-base --is-ancestor "$base" "$old" || fail "origin/main has commits that main doesn't have."

state=$common/sign-and-push
mkdir -p "$state"
touch "$state/signed" "$state/moves"

# The new hash of every commit signed in a run that was stopped.
declare -A earlier=()
while read -r from to; do earlier[$from]=$to; done <"$state/signed"

is_signed() {
  # Reads to the end: stopping early could fail the pipe and make a signed commit look unsigned.
  [ -n "$(git cat-file commit "$1" | sed -n '1,/^$/{/^gpgsig/p}')" ]
}

# The commits to make anew, parents first: those without a signature and all their descendants.
declare -A renew=()
todo=()
ready=0
while read -r commit parents; do
  [ -n "$commit" ] || continue
  again=
  for parent in $parents; do
    if [ -n "${renew[$parent]:-}" ]; then again=yes; fi
  done
  if [ -n "$again" ] || ! is_signed "$commit"; then
    renew[$commit]=yes
    todo+=("$commit")
    if [ -n "${earlier[$commit]:-}" ]; then ready=$((ready + 1)); fi
  fi
done <<<"$(git rev-list --reverse --topo-order --parents "$base..$old")"

# Lines of "<version> <commit>", oldest first, for every commit up to $1 that changed versionName.
versions() {
  git log --reverse --topo-order --format='commit %H' -p -U0 --no-color --no-ext-diff --no-textconv \
    -G'versionName = "' "$1" -- app/build.gradle.kts |
    awk '/^commit / { commit = $2 } /^\+ *versionName = "/ { split($0, part, "\""); print part[2], commit }'
}

# Sets tags to the versions up to $1 that need a new tag, as lines of "<version> <commit>", and unpushed to all tags
# that aren't on origin. A tag on origin is never touched.
find_tags() {
  local version commit name target signed
  local -A on_main=() on_origin=() good=() seen=()
  while read -r commit; do on_main[$commit]=yes; done < <(git rev-list "$1")
  while read -r _ name; do [ -z "$name" ] || on_origin[${name#refs/tags/}]=yes; done <<<"$remote_tags"
  while read -r name target signed; do
    if [ "$signed" = signed ] && [ -n "${on_main[$target]:-}" ] && [ -z "${renew[$target]:-}" ]; then
      good[$name]=yes
    fi
  done < <(git for-each-ref 'refs/tags/v*' \
    --format='%(refname:strip=2) %(if)%(*objectname)%(then)%(*objectname)%(else)%(objectname)%(end) %(if)%(contents:signature)%(then)signed%(end)')
  tags=()
  unpushed=()
  while read -r version commit; do
    if [ -z "$version" ] || [ -n "${on_origin[v$version]:-}" ] || [ -n "${seen[$version]:-}" ]; then continue; fi
    seen[$version]=yes
    unpushed+=("v$version")
    if [ -z "${good[v$version]:-}" ]; then tags+=("$version $commit"); fi
  done <<<"$(versions "$1")"
}
find_tags "$old"

# What main was before and after each signing that hasn't been reported after a finished push.
print_moves() {
  local from to
  while read -r from to; do
    git merge-base --is-ancestor "$to" refs/heads/main 2>/dev/null || continue
    echo "main moved from $from to $to. Move each open branch with:"
    echo "  git rebase --onto main $from <branch>"
  done <"$state/moves"
}

if [ ${#todo[@]} = 0 ] && [ ${#unpushed[@]} = 0 ] && [ "$base" = "$old" ]; then
  echo "Everything is signed, tagged and pushed already."
  print_moves
  [ -n "$dry_run" ] || rm -rf "$state"
  exit
fi

left=$((${#todo[@]} - ready))
if [ ${#todo[@]} -gt 0 ]; then
  echo "Commits to sign: $left$([ "$ready" = 0 ] || echo " (and $ready signed last time)"). Main's commits after origin/main get new hashes."
fi
if [ ${#tags[@]} -gt 0 ]; then
  echo "Tags to sign: ${#tags[@]}, from v${tags[0]%% *} to v${tags[-1]%% *}."
fi
echo "Pushes main ($(git rev-list --count "$base..$old") new commits) and ${#unpushed[@]} tags to origin, without force. Signatures to make: $((left + ${#tags[@]}))."
[ -z "$dry_run" ] || exit 0
[ -t 0 ] || fail "This asks before it starts, so run it in a terminal."
# Enter alone goes on, the end of the input (Ctrl+D) doesn't.
read -rp "Go on? [Y/n] " answer || answer=no
case $answer in "" | y | Y | yes) ;; *) fail "Nothing changed." ;; esac

again="Run this again to go on from there."
trap 'echo >&2; fail "Stopped. Everything signed so far is kept. $again"' INT TERM

# Prints a commit's message byte by byte.
message() { git cat-file commit "$1" | sed '1,/^$/d'; }

sign_commit() {
  local commit=$1 new=$2 fields
  shift 2
  mapfile -t fields < <(git log -1 --date=raw --format='%an%n%ae%n%ad%n%cn%n%ce%n%cd%n%T' "$commit")
  message "$commit" |
    GIT_AUTHOR_NAME=${fields[0]} GIT_AUTHOR_EMAIL=${fields[1]} GIT_AUTHOR_DATE="@${fields[2]}" \
      GIT_COMMITTER_NAME=${fields[3]} GIT_COMMITTER_EMAIL=${fields[4]} GIT_COMMITTER_DATE="@${fields[5]}" \
      git commit-tree -S "$@" "${fields[6]}" >"$new"
}

# Everything about the commits after origin/main except hashes and signatures.
describe() {
  git log --topo-order --date=raw --format='%T%n%an%n%ae%n%ad%n%cn%n%ce%n%cd%n%B' "$base..$1"
}

if [ ${#todo[@]} -gt 0 ]; then
  declare -A new_of=()
  count=0
  for commit in "${todo[@]}"; do
    count=$((count + 1))
    parents=()
    for parent in $(git rev-parse "$commit^@"); do parents+=("${new_of[$parent]:-$parent}"); done
    known=${earlier[$commit]:-}
    # Only if it still exists and origin/main hasn't moved below it.
    if [ -n "$known" ] && [ "$(git rev-parse -q --verify "$known^@" 2>/dev/null || true)" = "$(printf '%s\n' "${parents[@]}")" ]; then
      new_of[$commit]=$known
      continue
    fi
    printf '\rSigning commit %d of %d ' "$count" "${#todo[@]}"
    options=()
    for parent in "${parents[@]}"; do options+=(-p "$parent"); done
    sign_commit "$commit" "$state/new" "${options[@]}" || {
      echo
      fail "Signing failed. main is unchanged, $((count - 1)) signed commits are kept. $again"
    }
    new_of[$commit]=$(<"$state/new")
    echo "$commit ${new_of[$commit]}" >>"$state/signed"
  done
  echo
  new=${new_of[$old]}
  [ "$(git rev-parse "$old^{tree}")" = "$(git rev-parse "$new^{tree}")" ] &&
    [ "$(describe "$old" | sha256sum)" = "$(describe "$new" | sha256sum)" ] ||
    fail "The signed commits differ from the old ones, so main stays as it was."
  # Before main moves, so that the old tip is known even if this stops right after.
  echo "$old $new" >>"$state/moves"
  # Only if main is still where it was. The files and the index already match, as the tree is the same.
  git update-ref -m "sign-and-push: sign commits" refs/heads/main "$new" "$old" ||
    fail "main has changed in the meantime and stays as it is. $again"
  : >"$state/signed"
  echo "Signed: main has the same contents as before."
  renew=()
  find_tags "$new"
else
  new=$old
fi

count=0
for line in "${tags[@]}"; do
  read -r version commit <<<"$line"
  count=$((count + 1))
  printf '\rSigning tag %d of %d ' "$count" "${#tags[@]}"
  GIT_COMMITTER_DATE="@$(git log -1 --date=raw --format=%cd "$commit")" \
    git tag -s -f -m "Zulix $version" "v$version" "$commit" >/dev/null || {
    echo
    fail "Signing failed. main is signed, and so are $((count - 1)) of these tags. Nothing is pushed yet. $again"
  }
done
[ ${#tags[@]} = 0 ] || echo

refs=("$new:refs/heads/main")
for tag in "${unpushed[@]}"; do refs+=("refs/tags/$tag:refs/tags/$tag"); done
echo "Pushing."
# All or nothing. push.followTags could add other tags. Quiet, or it prints a line for each tag.
git push -q --atomic --no-follow-tags origin "${refs[@]}" ||
  fail "The push failed, so nothing is on origin yet. main and its tags are signed here. $again"
echo "Pushed main and ${#unpushed[@]} tags."
print_moves
rm -rf "$state"
