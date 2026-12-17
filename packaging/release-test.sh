#!/usr/bin/env bash
# Checks packaging/release.sh against made-up artefacts: a complete run
# passes, each way a run can be wrong is refused, and the release calls go to
# a stand-in gh, so nothing is released. CI runs it on every push; it needs
# only bash and a sha256 tool.
set -euo pipefail

cd "$(dirname "$0")/.."
work="$(mktemp -d "${TMPDIR:-/tmp}/tau-release-test.XXXXXX")"
trap 'rm -rf "$work"' EXIT
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
failures=0

# A run's artefacts as installers.yml uploads them, for the given version.
fake_run() {
	local in="$1" version="$2" p os arch dir
	rm -rf "$in"
	for p in macos-arm64 macos-x64 windows-x64 windows-arm64 linux-x64 linux-arm64; do
		dir="$in/tau-$p"
		mkdir -p "$dir"
		arch="${p#*-}"
		case "$p" in
			macos-*) os=mac; echo "$p" > "$dir/tau-$version-$os-$arch.dmg" ;;
			windows-*) os=windows; echo "$p" > "$dir/tau-$version-$os-$arch.msi" ;;
			linux-*) os=linux
				echo "$p deb" > "$dir/tau-$version-$os-$arch.deb"
				echo "$p appimage" > "$dir/tau-$version-$os-$arch.AppImage" ;;
		esac
		(cd "$dir" && sha256 -- tau-* > "SHA256SUMS-$p.txt")
	done
	mkdir -p "$in/jar"
	echo jar > "$in/jar/tau.jar"
}

expect() {
	local want="$1" what="$2"; shift 2
	if OUT="$work/out" DRY_RUN=1 "$@" > "$work/log" 2>&1; then got=pass; else got=fail; fi
	if [[ "$got" == "$want" ]]; then
		echo "ok   $what"
	else
		echo "FAIL $what (expected $want, got $got)"; sed 's/^/     /' "$work/log"
		failures=$((failures + 1))
	fi
}

in="$work/in"

fake_run "$in" 1.0.0-beta.1
expect pass "a beta tag's run is gathered" packaging/release.sh "$in" v1.0.0-beta.1
[[ "$(wc -l < "$work/out/assets/SHA256SUMS.txt")" -eq 9 ]] || { echo "FAIL SHA256SUMS.txt lists 9 files"; failures=$((failures + 1)); }
(cd "$work/out/assets" && sha256 -c SHA256SUMS.txt >/dev/null) || { echo "FAIL SHA256SUMS.txt matches the files"; failures=$((failures + 1)); }
[[ -f "$work/out/assets/tau-1.0.0-beta.1.jar" ]] || { echo "FAIL the jar carries the version"; failures=$((failures + 1)); }
grep -q "tau-1.0.0-beta.1-windows-arm64.msi" "$work/out/notes.md" || { echo "FAIL the notes list the files"; failures=$((failures + 1)); }

# The notes carry the changelog's section for the version, or Unreleased while
# it has none, whatever line endings the checkout gave the changelog.
printf '%s\n' '# Changelog' '' '## Unreleased (1.0.0)' '' '- New in the beta' '' '## 0.9.0' '' '- Older' > "$work/changes.md"
sed 's/$/\r/' "$work/changes.md" > "$work/changes-crlf.md"
for log in changes changes-crlf; do
	if CHANGELOG="$work/$log.md" OUT="$work/out" DRY_RUN=1 packaging/release.sh "$in" v1.0.0-beta.1 > "$work/log" 2>&1 \
		&& grep -q '^## What.s new' "$work/out/notes.md" && grep -q 'New in the beta' "$work/out/notes.md" \
		&& ! grep -q 'Older' "$work/out/notes.md"; then
		echo "ok   the notes carry the Unreleased section ($log)"
	else
		echo "FAIL the notes carry the Unreleased section ($log)"; sed 's/^/     /' "$work/log" "$work/out/notes.md"; failures=$((failures + 1))
	fi
done
expect fail "a run built at another version is refused" packaging/release.sh "$in" v1.0.0

fake_run "$in" 1.0.0
expect pass "a launch tag's run is gathered" packaging/release.sh "$in" v1.0.0
expect fail "a tag that is not a version is refused" packaging/release.sh "$in" v1.0

fake_run "$in" 1.0.0-SNAPSHOT
expect fail "SNAPSHOT installers are refused for a tag" packaging/release.sh "$in" v1.0.0
expect pass "a hand-started run is checked as a dry run" packaging/release.sh "$in" 1.0.0-SNAPSHOT

fake_run "$in" 1.0.0
mv "$in/tau-windows-arm64/tau-1.0.0-windows-arm64.msi" "$in/tau-windows-arm64/tau-1.0.0-windows-x64.msi"
(cd "$in/tau-windows-arm64" && sha256 -- tau-* > SHA256SUMS-windows-arm64.txt)
expect fail "an installer named for another architecture is refused" packaging/release.sh "$in" v1.0.0

fake_run "$in" 1.0.0
echo tampered >> "$in/tau-linux-x64/tau-1.0.0-linux-x64.deb"
expect fail "an installer that does not match its checksums is refused" packaging/release.sh "$in" v1.0.0

# Git Bash's sha256sum on the Windows runners marks each name binary: "<hash> *<name>".
fake_run "$in" 1.0.0
sed -i.bak 's/  tau-/ *tau-/' "$in/tau-windows-x64/SHA256SUMS-windows-x64.txt" && rm "$in/tau-windows-x64/SHA256SUMS-windows-x64.txt.bak"
expect pass "checksums in the binary-mode form are read" packaging/release.sh "$in" v1.0.0

fake_run "$in" 1.0.0
(cd "$in/tau-linux-x64" && sha256 -- tau-1.0.0-linux-x64.deb > SHA256SUMS-linux-x64.txt)
expect fail "an installer missing from its checksums is refused" packaging/release.sh "$in" v1.0.0

fake_run "$in" 1.0.0
rm -rf "$in/tau-macos-x64"
expect fail "a missing platform is refused" packaging/release.sh "$in" v1.0.0

fake_run "$in" 1.0.0
rm -rf "$in/jar"
expect fail "a missing jar is refused" packaging/release.sh "$in" v1.0.0

# The release half, with a stand-in gh that logs what it is asked and answers
# release view as FAKE_RELEASE says: none, draft or published.
mkdir -p "$work/bin"
cat > "$work/bin/gh" <<'EOF'
#!/usr/bin/env bash
echo "$*" >> "$GH_LOG"
case "$1 $2" in
	"release view")
		case "$FAKE_RELEASE" in
			none) exit 1 ;;
			draft) if [[ "$*" == *isDraft* ]]; then echo true
				elif [[ "$*" == *assets* ]]; then [[ -z "${FAKE_ASSETS_FAIL:-}" ]] || exit 1; printf '%s\n' ${FAKE_ASSETS:-}
				else echo "https://example.invalid/draft"; fi ;;
			published) echo false ;;
		esac ;;
	"release create" | "release upload" | "release edit" | "release delete-asset") ;;
	*) echo "unexpected gh $*" >&2; exit 9 ;;
esac
EOF
chmod +x "$work/bin/gh"
release() {
	local state="$1"; shift
	: > "$work/gh.log"
	PATH="$work/bin:$PATH" GH_LOG="$work/gh.log" FAKE_RELEASE="$state" OUT="$work/out" \
		packaging/release.sh "$@" > "$work/log" 2>&1
}
check() {
	local what="$1"; shift
	if "$@"; then echo "ok   $what"; else
		echo "FAIL $what"; sed 's/^/     /' "$work/log" "$work/gh.log"; failures=$((failures + 1))
	fi
}
# The create call's arguments, on one line.
create_call() { grep '^release create' "$work/gh.log" || true; }

fake_run "$in" 1.0.0-beta.1
beta_created() {
	release none "$in" v1.0.0-beta.1 || return 1
	[[ "$(create_call)" == "release create v1.0.0-beta.1 --draft --verify-tag "*"--prerelease "*SHA256SUMS.txt* ]]
}
check "a beta tag makes a draft pre-release" beta_created
draft_replaced() {
	release draft "$in" v1.0.0-beta.1 || return 1
	grep -q '^release upload v1.0.0-beta.1 --clobber' "$work/gh.log" \
		&& grep -q '^release edit v1.0.0-beta.1 .*--prerelease=true' "$work/gh.log" \
		&& [[ -z "$(create_call)" ]]
}
check "a draft for the tag has its files replaced" draft_replaced
stray_removed() {
	FAKE_ASSETS="tau-1.0.0-beta.1-mac-arm64.dmg Tau-Setup-fix.exe SHA256SUMS.txt" release draft "$in" v1.0.0-beta.1 || return 1
	grep -q '^release delete-asset v1.0.0-beta.1 --yes -- Tau-Setup-fix.exe$' "$work/gh.log" \
		&& ! grep -qE '^release delete-asset .*(tau-1.0.0-beta.1-mac-arm64.dmg|SHA256SUMS.txt)' "$work/gh.log"
}
check "a draft keeps only this run's files" stray_removed
unlisted_draft_stops() { ! FAKE_ASSETS_FAIL=1 release draft "$in" v1.0.0-beta.1 && ! grep -q '^release delete-asset' "$work/gh.log"; }
check "a draft whose files cannot be listed stops the run" unlisted_draft_stops
published_untouched() {
	! release published "$in" v1.0.0-beta.1 && ! grep -qE '^release (create|upload|edit)' "$work/gh.log"
}
check "a published release is never changed" published_untouched

fake_run "$in" 1.0.0
launch_created() {
	release none "$in" v1.0.0 || return 1
	[[ "$(create_call)" == "release create v1.0.0 --draft --verify-tag --title Tau by Covia 1.0.0 "* && "$(create_call)" != *--prerelease* ]]
}
check "a launch tag makes a draft that is not a pre-release" launch_created

fake_run "$in" 1.0.0-SNAPSHOT
snapshot_refused() { ! release none "$in" 1.0.0-SNAPSHOT && [[ -z "$(create_call)" ]]; }
check "a SNAPSHOT is never released" snapshot_refused

if (( failures > 0 )); then
	echo "$failures check(s) failed"
	exit 1
fi
echo "All release checks passed"
