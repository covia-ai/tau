#!/usr/bin/env bash
# Names the Covia this checkout of Tau would be built on, as lines for
# GITHUB_OUTPUT: covia-version (covia.version in pom.xml), and for a SNAPSHOT
# covia-commit and the convex-commit Covia pins (empty when its Convex is a
# release). For a released Covia both commits are empty.
#
#   find-covia.sh [REF]    a Covia branch, tag or full commit id (default develop)
#
# It fails, saying why, when REF names nothing, when a commit is on no branch
# or tag of Covia's repository, or when a commit is named and pom.xml asks for
# a released Covia, which it could not change.
#
# COVIA_REPO and COVIA_RAW stand in for GitHub in tests.
set -euo pipefail

ref="${1:-develop}"
repo="${COVIA_REPO:-https://github.com/covia-ai/covia.git}"
raw="${COVIA_RAW:-https://raw.githubusercontent.com/covia-ai/covia}"

die() { echo "::error::$*" >&2; exit 1; }
property() { sed -n "s:.*<$1>\(.*\)</$1>.*:\1:p" | head -1; }

[[ "$ref" =~ ^[0-9A-Za-z][0-9A-Za-z._/-]*$ ]] || die "Not a Covia branch, tag or commit: $ref"
version="$(property covia.version < pom.xml)"
[[ -n "$version" ]] || die "No covia.version property found in pom.xml"
covia="" convex=""

if [[ "$version" != *-SNAPSHOT ]]; then
	[[ "$ref" == develop ]] || die "Covia $ref was asked for, but pom.xml names the released Covia $version, which is what would be built on. Leave the Covia commit empty."
else
	if [[ "$ref" =~ ^[0-9a-f]{40}$ ]]; then
		# GitHub also serves commits that exist only in someone's fork, so ask Covia's own branches and tags.
		history="$(mktemp -d)"
		trap 'rm -rf "$history"' EXIT
		git clone -q --bare --filter=tree:0 "$repo" "$history" || die "Could not read Covia's history to look for $ref"
		on="$(git -C "$history" for-each-ref --count=1 --contains "$ref" refs/heads refs/tags 2> /dev/null)" || on=""
		[[ -n "$on" ]] || die "Covia has no commit $ref on any branch or tag"
		covia="$ref"
	else
		found="$(git ls-remote "$repo" "refs/heads/$ref" "refs/tags/$ref" "refs/tags/$ref^{}")" || die "Could not ask Covia's repository for $ref"
		# An annotated tag's own id comes first and its commit (^{}) last; a branch wins over a tag.
		covia="$(awk '$2 ~ /^refs\/heads\// { b = $1 } $2 ~ /^refs\/tags\// { t = $1 } END { print (b != "") ? b : t }' <<< "$found")"
		[[ -n "$covia" ]] || die "Covia has no branch or tag called $ref. Name a commit by its full 40-character id."
	fi
	pom="$(curl -fsSL --retry 3 "$raw/$covia/pom.xml")" || die "Could not read Covia's pom.xml at $covia"
	convex_version="$(property convex.version <<< "$pom")"
	if [[ "$convex_version" == *-SNAPSHOT ]]; then
		convex="$(property convex.commit <<< "$pom")"
		[[ "$convex" =~ ^[0-9a-f]{40}$ ]] || die "Covia $covia names Convex $convex_version but pins no Convex commit"
	fi
fi

echo "covia-version=$version"
echo "covia-commit=$covia"
echo "convex-commit=$convex"
