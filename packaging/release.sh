#!/usr/bin/env bash
# Gathers one Installers run's output into a GitHub release: checks every
# platform's installers against their own checksums and against the version,
# adds the jar, writes one SHA256SUMS.txt and the release notes, then creates
# a draft release for the tag (a pre-release when the version has a suffix,
# such as 1.0.0-beta.2). A person reads the draft and publishes it.
#
#   packaging/release.sh IN TAG       IN holds the run's artefacts, one folder each
#
# Environment:
#   DRY_RUN=1   check and stage everything in OUT, but make no release
#   OUT         staging folder (default target/release)
#   GH_REPO     the repository to release in (gh's default otherwise)
#   CHANGELOG   the changelog the notes are taken from (default CHANGELOG.md)
#   ALLOW_SNAPSHOT_COVIA=true   release a tag built on a SNAPSHOT Covia
#               (packaging/covia-record.sh); refused otherwise
#
# The jar artefact carries covia-build.txt, the record of the Covia the jar
# was built against. For a tag it must be there and pass
# packaging/covia-record.sh check, and the notes name it.
#
# TAG is v<version>, as packaging/set-version.sh takes it. Without a tag
# (a hand-started run) pass the pom's version with DRY_RUN=1, so the gathering
# is still checked. Re-running for a tag whose release is still a draft
# replaces its files and notes and removes any file this run did not make; a
# published release is never changed.
set -euo pipefail

cd "$(dirname "$0")/.."
IN="${1:?usage: packaging/release.sh <artefacts folder> <tag>}"
TAG="${2:?usage: packaging/release.sh <artefacts folder> <tag>}"
OUT="${OUT:-target/release}"
CHANGELOG="${CHANGELOG:-CHANGELOG.md}"
PLATFORMS=(macos-arm64 macos-x64 windows-x64 windows-arm64 linux-x64 linux-arm64)

die() { echo "::error::$*" >&2; exit 1; }
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }

version="${TAG#v}"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]] || die "Not a release tag: $TAG (expected v1.0.0 or v1.0.0-beta.1)"
prerelease=false
[[ "$version" == *-* ]] && prerelease=true
if [[ -z "${DRY_RUN:-}" && "$version" == *SNAPSHOT* ]]; then
	die "A SNAPSHOT is never released: tag a version"
fi

# A tag's build must say which Covia it holds, and that Covia must be one a
# release may be built on. A hand-started run from a branch passes the pom's
# version in place of a tag, so this rule does not apply to it.
record="$IN/jar/covia-build.txt"
if [[ "$TAG" == v* ]]; then
	packaging/covia-record.sh check "$record" || exit 1
fi

# The installer types each platform's artefact must hold, and the name
# package.sh gives the operating system in a file name.
types() {
	case "$1" in
		macos-*) echo dmg ;;
		windows-*) echo msi ;;
		linux-*) echo "deb AppImage" ;;
	esac
}
os_name() {
	case "$1" in
		macos-*) echo mac ;;
		windows-*) echo windows ;;
		linux-*) echo linux ;;
	esac
}

rm -rf "$OUT"
mkdir -p "$OUT/assets"

for p in "${PLATFORMS[@]}"; do
	dir="$IN/tau-$p"
	[[ -d "$dir" ]] || die "No tau-$p artefact"
	sums=("$dir"/SHA256SUMS-*.txt)
	[[ -f "${sums[0]}" ]] || die "tau-$p has no checksum file"
	(cd "$dir" && sha256 -c "$(basename "${sums[0]}")" >/dev/null) || die "tau-$p does not match its checksums"
	for t in $(types "$p"); do
		want="tau-$version-$(os_name "$p")-${p#*-}.$t"
		[[ -f "$dir/$want" ]] || die "tau-$p has no $want (found: $(cd "$dir" && printf '%s ' *))"
		# sha256 -c checks only the files its list names: an installer left off
		# the list would be released unchecked, under a checksum made here.
		awk '{ n = $2; sub(/^\*/, "", n); print n }' "${sums[0]}" | grep -qxF "$want" \
			|| die "tau-$p's checksums do not list $want"
		[[ ! -e "$OUT/assets/$want" ]] || die "Two artefacts hold $want"
		cp "$dir/$want" "$OUT/assets/"
	done
	# Nothing else may ride along: an installer named for another version or
	# architecture means the run built something other than this release.
	for f in "$dir"/*; do
		name="$(basename "$f")"
		[[ "$name" == SHA256SUMS-*.txt || -e "$OUT/assets/$name" ]] || die "tau-$p holds an unexpected file: $name"
	done
done

jar="$IN/jar/tau.jar"
[[ -f "$jar" ]] || die "No jar artefact"
cp "$jar" "$OUT/assets/tau-$version.jar"

(cd "$OUT/assets" && sha256 -- * > ../SHA256SUMS.txt && mv ../SHA256SUMS.txt .)

# The notes: the changelog's section for this version (or Unreleased, while
# the version has none of its own), then what to download and how to check it.
# Line endings are dropped first: a checkout with core.autocrlf gives the
# changelog CRLF, and a heading with a CR would match nothing.
base="${version%%-*}"
changes="$(tr -d '\r' < "$CHANGELOG" | awk -v v="$version" -v b="$base" '
	/^## / {
		if (found) exit
		h = substr($0, 4)
		if (h == v || index(h, v " ") == 1 || h == "Unreleased (" b ")" || h == "Unreleased") { found = 1; next }
	}
	found { print }
')"
label() {
	case "$1" in
		*-mac-arm64.dmg) echo "macOS, Apple silicon" ;;
		*-mac-x64.dmg) echo "macOS, Intel" ;;
		*-windows-x64.msi) echo "Windows, x64" ;;
		*-windows-arm64.msi) echo "Windows on Arm" ;;
		*-linux-x64.deb) echo "Debian and Ubuntu, x64" ;;
		*-linux-arm64.deb) echo "Debian and Ubuntu, Arm" ;;
		*-linux-x64.AppImage) echo "Other Linux (AppImage), x64" ;;
		*-linux-arm64.AppImage) echo "Other Linux (AppImage), Arm" ;;
		*.jar) echo "Any computer with Java 25 or later" ;;
		*) echo "Checksums of every file" ;;
	esac
}
{
	echo "## Download"
	echo
	echo "| For | File |"
	echo "|---|---|"
	for f in "$OUT"/assets/*; do
		echo "| $(label "$(basename "$f")") | \`$(basename "$f")\` |"
	done
	echo
	echo "Each installer brings its own Java runtime. Check a download with"
	echo "\`shasum -a 256 -c SHA256SUMS.txt --ignore-missing\` on macOS or"
	echo "\`sha256sum -c SHA256SUMS.txt --ignore-missing\` on Linux."
	if [[ -f "$record" ]]; then
		echo
		packaging/covia-record.sh notes "$record"
	fi
	if [[ -n "$changes" ]]; then
		echo
		echo "## What's new"
		echo "$changes"
	fi
} > "$OUT/notes.md"

echo "Tau $version (pre-release: $prerelease)"
ls -l "$OUT/assets"

if [[ -n "${DRY_RUN:-}" ]]; then
	echo "Dry run: no release made."
	exit 0
fi

if state="$(gh release view "$TAG" --json isDraft --jq .isDraft 2>/dev/null)"; then
	[[ "$state" == true ]] || die "$TAG is already published: delete it by hand to release again"
	echo "Replacing the files of the draft $TAG"
	gh release upload "$TAG" --clobber "$OUT"/assets/*
	# Only this run's files: anything else on the draft was not built here and
	# is not in SHA256SUMS.txt, so it would be published beside the installers.
	on_draft="$(gh release view "$TAG" --json assets --jq '.assets[].name')" || die "Could not list the files of the draft $TAG"
	while IFS= read -r name; do
		[[ -z "$name" || -f "$OUT/assets/$name" ]] || gh release delete-asset "$TAG" --yes -- "$name"
	done <<< "$on_draft"
	gh release edit "$TAG" --notes-file "$OUT/notes.md" --prerelease="$prerelease"
else
	args=(--draft --verify-tag --title "Tau by Covia $version" --notes-file "$OUT/notes.md")
	[[ "$prerelease" == true ]] && args+=(--prerelease)
	gh release create "$TAG" "${args[@]}" "$OUT"/assets/*
fi
echo "Draft: $(gh release view "$TAG" --json url --jq .url)"
