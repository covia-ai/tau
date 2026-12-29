#!/bin/sh
# Covia for the loop, from GitHub's develop as the sibling checkout's origin has
# it, never that checkout's own branches or working tree (other sessions work
# there). A fetch brings in origin's commits and changes neither.
#   covia.sh status          what develop has gained since the installed build,
#                            and whether any of it touches store formats
#   covia.sh install [ref]   build that commit, tag or branch of origin's
#                            (default: develop) outside the checkout and
#                            install the modules Tau needs
# The installed commit is recorded in ~/.tau/code/.covia-installed.
set -e
# Default: the covia checkout beside this repository's main checkout (from a
# worktree too).
common=$(git -C "$(dirname "$0")" rev-parse --path-format=absolute --git-common-dir)
covia="${COVIA_DIR:-$(dirname "$(dirname "$common")")/covia}"
home="${TAU_HOME:-$HOME/.tau}"
mark="$home/code/.covia-installed"
modules="venue,workbench,covia-discord,covia-telegram,covia-claude-code,covia-speech"
installed=$(cat "$mark" 2>/dev/null || true)

# Never go on with an old copy: it could be older than the installed build.
# Nobody is there to answer a sign-in prompt or notice a stalled download.
fetch() {
	GIT_TERMINAL_PROMPT=0 GCM_INTERACTIVE=never git -c http.lowSpeedLimit=1000 -c http.lowSpeedTime=60 -C "$covia" fetch -q --no-write-fetch-head origin || { echo "ERROR: cannot fetch Covia from origin" >&2; exit 4; }
}
# The commit that a full or short commit id names, if it is here.
byId() {
	case "$1" in *[!0-9a-f]*) return 1 ;; esac
	id=$(git -C "$covia" rev-parse -q --verify "$1^{commit}") || return 1
	# A branch of the checkout's own may look like an id
	case "$id" in "$1"*) echo "$id" ;; *) return 1 ;; esac
}
# The commit a branch of origin's, a tag or a commit id names. A branch of the
# checkout's own is never meant.
commit() {
	git -C "$covia" rev-parse -q --verify "refs/remotes/origin/$1^{commit}" \
		|| git -C "$covia" rev-parse -q --verify "refs/tags/$1^{commit}" \
		|| byId "$1" \
		|| { echo "ERROR: origin has no Covia branch, tag or commit $1" >&2; return 1; }
}

case "$1" in
status)
	fetch
	develop=$(commit develop)
	version=$(git -C "$covia" show "$develop:pom.xml" | sed -n 's:.*<version>\(.*-SNAPSHOT\)</version>.*:\1:p' | head -1)
	echo "installed: ${installed:-none}"
	echo "develop:   $develop ($version)"
	[ -n "$installed" ] || exit 0
	[ "$installed" = "$develop" ] && { echo "up to date"; exit 0; }
	echo "--- commits"
	git -C "$covia" log --no-merges --format='%h %s' "$installed..$develop"
	echo "--- main code changed"
	git -C "$covia" diff --stat "$installed" "$develop" -- '*/src/main/**' | tail -15
	echo "--- store formats (venue migrations, adapter state versions)"
	# The venue version at a commit, wherever VenueMigrations.java lives
	# then. Not finding it is an error, never "unchanged".
	venueVersion() {
		local f
		f=$(git -C "$covia" ls-tree -r --name-only "$1" | grep '/VenueMigrations\.java$' | head -1)
		[ -n "$f" ] && git -C "$covia" show "$1:$f" \
			| sed -n 's/.*long VERSION *= *\([0-9]*\);.*/\1/p' | head -1
	}
	old=$(venueVersion "$installed"); new=$(venueVersion "$develop")
	if [ -z "$old" ] || [ -z "$new" ]; then
		echo "ERROR: cannot read the venue version (VenueMigrations.java) at both commits" >&2
		exit 3
	fi
	[ "$old" = "$new" ] && echo "venue version unchanged ($new)" || echo "CHANGED: venue version $old -> $new"
	git -C "$covia" diff -G 'stateVersion|stateSteps' --stat "$installed" "$develop" -- '*/src/main/**' | tail -5
	;;
install)
	# A commit already here, as when rolling back, needs no network.
	byId "${2:-develop}" >/dev/null || fetch
	sha=$(commit "${2:-develop}")
	dir="${TMPDIR:-${TEMP:-/tmp}}/covia-$sha"
	rm -rf "$dir" && mkdir -p "$dir"
	git -C "$covia" archive "$sha" | tar -x -C "$dir"
	(cd "$dir" && mvn -q install -DskipTests -pl "$modules" -am)
	mkdir -p "$(dirname "$mark")" && echo "$sha" > "$mark"
	rm -rf "$dir"
	echo "installed $sha"
	;;
*)
	echo "usage: covia.sh status | install [ref]" >&2; exit 64
	;;
esac
