#!/usr/bin/env bash
# Decides whether a release tag may be built, before anything is. The
# Installers workflow runs it first on a v* tag, with that tag checked out.
#
#   packaging/release-check.sh TAG
#
# A tag with a suffix (v1.0.0-rc.1) is a candidate: its commit must be on the
# qa branch, where CI and Platforms must both have passed on it (a pass on
# another branch, such as develop's nightly run, does not count). A tag without
# one (v1.0.0) is a release: the same, and a candidate of that version must
# have been built from the very same commit. docs/RELEASE.md has the steps.
#
# Reads the repository in the current folder, which needs its tags and
# origin/qa, and asks GitHub about the runs through gh (GH_TOKEN, GH_REPO).
# An answer that cannot be had counts as no.
set -euo pipefail

die() { echo "::error::$*" >&2; exit 1; }

tag="${1:?usage: packaging/release-check.sh <tag>}"
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]] \
	|| die "Not a release tag: $tag (expected v1.0.0, or v1.0.0-rc.1 for a candidate)"
commit="$(git rev-parse --verify 'HEAD^{commit}')"

git rev-parse --verify --quiet 'refs/remotes/origin/qa^{commit}' > /dev/null \
	|| die "There is no qa branch to release from"
git merge-base --is-ancestor "$commit" refs/remotes/origin/qa \
	|| die "$tag is at $commit, which is not on qa: a release is tested there first"

# Whether a workflow has a successful run on this commit; further arguments narrow it.
passed() {
	local workflow="$1" id
	shift
	id="$(gh run list --workflow "$workflow" --commit "$commit" --status success --limit 1 \
		--json databaseId --jq '.[0].databaseId // empty' "$@")" || return 1
	[[ -n "$id" ]]
}

for workflow in ci.yml platforms.yml; do
	passed "$workflow" --branch qa || die "$workflow has not passed on $commit: wait for its run on qa, or fix what it found, then run this again"
done

if [[ "$tag" != *-* ]]; then
	candidate=""
	while IFS= read -r t; do
		if [[ -n "$t" ]] && passed installers.yml --branch "$t"; then candidate="$t"; break; fi
	done < <(git tag --points-at "$commit" --list "$tag-*")
	[[ -n "$candidate" ]] || die "No candidate of $tag was built from $commit: tag $tag-rc.1 there and try it first"
	echo "$tag is the commit tried as $candidate"
fi
echo "$tag at $commit: tested on qa"
