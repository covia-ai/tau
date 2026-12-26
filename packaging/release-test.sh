#!/usr/bin/env bash
# Checks packaging/release.sh against made-up artefacts: a complete run
# passes, each way a run can be wrong is refused, and the release calls go to
# a stand-in gh, so nothing is released. Then the rest of the release path
# that can be checked without a certificate: the Covia a tag may be built on
# (packaging/covia-record.sh), the signing of native libraries inside the jar
# with a stand-in codesign (packaging/macos/sign-jar-natives.sh), and the
# Installers workflow's own rules. Last, which tags may be released at all
# (packaging/release-check.sh). CI runs it on every push; it needs bash, git,
# a sha256 tool, zip and unzip.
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
	# The record of the Covia the jar holds: a released one unless FAKE_COVIA
	# names another, or none.
	if [[ "${FAKE_COVIA:-0.13.0}" != none ]]; then
		packaging/covia-record.sh write "$in/jar/covia-build.txt" "${FAKE_COVIA:-0.13.0}" \
			"${FAKE_COVIA_COMMIT-$covia_commit}" "$convex_commit" "$tau_commit" > /dev/null
	fi
}
covia_commit=0123456789abcdef0123456789abcdef01234567
convex_commit=89abcdef0123456789abcdef0123456789abcdef
tau_commit=456789abcdef0123456789abcdef0123456789ab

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

# The Covia a tag is built on. A released Covia passes and the notes name it;
# a SNAPSHOT is refused unless ALLOW_SNAPSHOT_COVIA=true, and then only with
# its commit on record, which the notes carry. A branch's run is not held to it.
fake_run "$in" 1.0.0
# shellcheck disable=SC2016 # the inner script expands its own arguments
check "the notes name the Covia a tag was built on" \
	bash -c 'OUT="$1" DRY_RUN=1 packaging/release.sh "$2" v1.0.0 > "$3" 2>&1 && grep -q "^## Built with" "$1/notes.md" && grep -q "Covia 0.13.0\." "$1/notes.md"' _ "$work/out" "$in" "$work/log"
FAKE_COVIA=none fake_run "$in" 1.0.0
expect fail "a tag with no record of its Covia is refused" packaging/release.sh "$in" v1.0.0
FAKE_COVIA=0.13.0-SNAPSHOT fake_run "$in" 1.0.0-beta.1
expect fail "a tag built on a SNAPSHOT Covia is refused" packaging/release.sh "$in" v1.0.0-beta.1
expect fail "only true allows a SNAPSHOT Covia" env ALLOW_SNAPSHOT_COVIA=false packaging/release.sh "$in" v1.0.0-beta.1
expect pass "a SNAPSHOT Covia is allowed when asked for" env ALLOW_SNAPSHOT_COVIA=true packaging/release.sh "$in" v1.0.0-beta.1
check "the notes name a SNAPSHOT Covia's commits" \
	grep -q "built from covia-ai/covia at \`$covia_commit\`" "$work/out/notes.md"
check "the notes name the Tau commit" grep -q "covia-ai/tau at \`$tau_commit\`" "$work/out/notes.md"
check "the notes name the Convex commit" grep -q "$convex_commit" "$work/out/notes.md"
FAKE_COVIA=0.13.0-SNAPSHOT FAKE_COVIA_COMMIT="" fake_run "$in" 1.0.0-beta.1
expect fail "a SNAPSHOT Covia with no commit on record is refused" env ALLOW_SNAPSHOT_COVIA=true packaging/release.sh "$in" v1.0.0-beta.1
FAKE_COVIA=0.13.0-SNAPSHOT fake_run "$in" 1.0.0-SNAPSHOT
expect pass "a branch's run on a SNAPSHOT Covia is still checked" packaging/release.sh "$in" 1.0.0-SNAPSHOT
packaging/covia-record.sh write "$work/released-convex.txt" 0.13.0-SNAPSHOT "$covia_commit" "" > /dev/null
expect pass "a SNAPSHOT Covia on a released Convex, with no Convex commit, still gets its notes" \
	packaging/covia-record.sh notes "$work/released-convex.txt"
expect fail "the jar job refuses a SNAPSHOT Covia for a tag before building" packaging/covia-record.sh check-version 0.13.0-SNAPSHOT
expect pass "the jar job allows a released Covia" packaging/covia-record.sh check-version 0.13.0
expect fail "a tag on a SNAPSHOT Covia must name the commit" env ALLOW_SNAPSHOT_COVIA=true packaging/covia-record.sh check-version 0.13.0-SNAPSHOT ""
expect pass "the jar job allows a named SNAPSHOT Covia when asked for" env ALLOW_SNAPSHOT_COVIA=true packaging/covia-record.sh check-version 0.13.0-SNAPSHOT "$covia_commit"

# Which Covia a run builds on (.github/actions/install-covia/find-covia.sh),
# against a repository of its own: develop, or one commit that is really there.
covia="$work/covia"
c() { git -C "$covia" -c user.name=t -c user.email=t@example.invalid -c commit.gpgsign=false -c tag.gpgsign=false "$@"; }
git init -q -b develop "$covia"
c config uploadpack.allowFilter true
for n in 1 2; do
	printf '<convex.version>0.8.21-SNAPSHOT</convex.version>\n<convex.commit>%s</convex.commit>\n' "$convex_commit" > "$covia/pom.xml"
	echo "$n" > "$covia/n"
	c add -A; c commit -q -m "$n"
	mkdir -p "$work/raw/$(c rev-parse HEAD)"; cp "$covia/pom.xml" "$work/raw/$(c rev-parse HEAD)/"
done
older="$(c rev-parse HEAD~1)" newest="$(c rev-parse HEAD)"
c tag -a -m release 1.2.3 "$older"
# In the repository but on no branch or tag, as a commit in someone's fork is on GitHub.
stray="$(c commit-tree -m stray "HEAD^{tree}")"
mkdir -p "$work/snapshot" "$work/released"
echo '<covia.version>0.13.0-SNAPSHOT</covia.version>' > "$work/snapshot/pom.xml"
echo '<covia.version>0.13.0</covia.version>' > "$work/released/pom.xml"
find_covia="$PWD/.github/actions/install-covia/find-covia.sh"
found() { # Tau's folder, ref, the Covia commit it should name
	(cd "$work/$1" && COVIA_REPO="file://$covia" COVIA_RAW="file://$work/raw" "$find_covia" ${2:+"$2"}) > "$work/found" || { cat "$work/found"; return 1; }
	grep -qx "covia-commit=$3" "$work/found"
}
expect pass "a run builds on Covia's develop unless told otherwise" found snapshot "" "$newest"
check "and names the Convex commit that Covia pins" grep -qx "convex-commit=$convex_commit" "$work/found"
expect pass "a run can build on one named Covia commit" found snapshot "$older" "$older"
expect pass "a tag of Covia's names its commit" found snapshot 1.2.3 "$older"
expect fail "a Covia commit that does not exist is refused" found snapshot "$covia_commit" "$covia_commit"
expect fail "a Covia commit on no branch or tag is refused" found snapshot "$stray" "$stray"
expect fail "a shortened Covia commit is refused" found snapshot "${older:0:8}" "$older"
expect fail "a pattern is not a Covia branch" found snapshot '*' "$newest"
expect pass "a released Covia needs no commit" found released "" ""
expect fail "a commit named where Tau is on a released Covia is refused" found released "$older" "$older"

# Git Bash on Windows has no zip: there Python's zipfile stands in, for the two
# ways it is called here (-qr JAR . and -q JAR ENTRY...).
if ! command -v zip > /dev/null; then
	mkdir -p "$work/zip"
	cat > "$work/zip/zip" <<'EOF'
#!/usr/bin/env bash
exec python -I -c '
import os, sys, zipfile
jar, names = sys.argv[2], sys.argv[3:]
if names == ["."]:
    names = sorted(os.path.relpath(os.path.join(d, f)).replace(os.sep, "/") for d, _, fs in os.walk(".") for f in fs)
kept = []
if os.path.exists(jar):
    with zipfile.ZipFile(jar) as z:
        kept = [(i, z.read(i)) for i in z.infolist() if i.filename not in names]
with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
    for i, data in kept:
        z.writestr(i, data)
    for n in names:
        z.write(n)
' "$@"
EOF
	chmod +x "$work/zip/zip"
	export PATH="$work/zip:$PATH"
fi

# The macOS native libraries inside the jar, signed through a stand-in
# codesign that marks a file it signs and reports what it marked.
cat > "$work/bin/codesign" <<'EOF'
#!/usr/bin/env bash
file="${!#}"
case " $* " in
	*" --verify "*) grep -aq 'SIGNED-BY' "$file" ;;
	*" -dvv "*)
		grep -aq 'SIGNED-BY' "$file" || { echo "$file: code object is not signed at all" >&2; exit 1; }
		if grep -aq 'SIGNED-BY:-' "$file"; then echo "Signature=adhoc" >&2; fi
		if grep -aq 'SIGNED-BY:.*runtime' "$file"; then echo "CodeDirectory v=20500 flags=0x10000(runtime)" >&2
		else echo "CodeDirectory v=20500 flags=0x0(none)" >&2; fi
		if grep -aq 'SIGNED-BY:.*timestamp' "$file"; then echo "Timestamp=today" >&2; fi ;;
	*)
		identity="" options=""
		while (( $# > 1 )); do
			case "$1" in
				--sign) identity="$2"; shift ;;
				--options) options+=" $2"; shift ;;
				--timestamp) options+=" timestamp" ;;
				--keychain) shift ;;
			esac
			shift
		done
		printf '\nSIGNED-BY:%s%s\n' "$identity" "$options" >> "$file" ;;
esac
EOF
chmod +x "$work/bin/codesign"
natives="$work/natives"
rm -rf "$natives"; mkdir -p "$natives/natives/darwin" "$natives/natives/linux" "$natives/com/sun/jna/darwin" "$natives/tau"
printf '\xcf\xfa\xed\xfe macho' > "$natives/natives/darwin/libopus.dylib"
printf '\xca\xfe\xba\xbe universal' > "$natives/com/sun/jna/darwin/libjnidispatch.jnilib"
printf '\xfe\xed\xfa\xcf no name' > "$natives/natives/darwin/plain"
printf '\xca\xfe\xba\xbe class' > "$natives/tau/Main.class"
printf '\x7fELF linux' > "$natives/natives/linux/libopus.so"
printf 'Main-Class: tau.Main\n' > "$natives/MANIFEST.MF"
(cd "$natives" && zip -qr "$work/natives.jar" .)
entries() { unzip -Z1 "$1" | sort; }
cp "$work/natives.jar" "$work/signed.jar"
natives_signed() {
	PATH="$work/bin:$PATH" packaging/macos/sign-jar-natives.sh "$work/signed.jar" "Developer ID Application: Test" > "$work/log" 2>&1 || return 1
	grep -q '3 native libraries signed' "$work/log" \
		&& [[ "$(entries "$work/signed.jar")" == "$(entries "$work/natives.jar")" ]] \
		&& unzip -p "$work/signed.jar" natives/darwin/libopus.dylib | grep -aq 'SIGNED-BY:Developer ID Application: Test runtime timestamp' \
		&& unzip -p "$work/signed.jar" com/sun/jna/darwin/libjnidispatch.jnilib | grep -aq 'SIGNED-BY' \
		&& unzip -p "$work/signed.jar" natives/darwin/plain | grep -aq 'SIGNED-BY' \
		&& ! unzip -p "$work/signed.jar" tau/Main.class | grep -aq 'SIGNED-BY' \
		&& ! unzip -p "$work/signed.jar" natives/linux/libopus.so | grep -aq 'SIGNED-BY' \
		&& cmp -s <(unzip -p "$work/signed.jar" MANIFEST.MF) <(unzip -p "$work/natives.jar" MANIFEST.MF)
}
check "every Mach-O library in the jar is signed, and nothing else changes" natives_signed
signed_passes() { PATH="$work/bin:$PATH" packaging/macos/sign-jar-natives.sh --verify "$work/signed.jar" > "$work/log" 2>&1; }
check "the signed jar passes the check" signed_passes
unsigned_refused() { ! PATH="$work/bin:$PATH" packaging/macos/sign-jar-natives.sh --verify "$work/natives.jar" > "$work/log" 2>&1; }
check "an unsigned library in the jar fails the check" unsigned_refused
cp "$work/natives.jar" "$work/adhoc.jar"
adhoc_refused() {
	PATH="$work/bin:$PATH" TAU_CODESIGN_TIMESTAMP=0 packaging/macos/sign-jar-natives.sh "$work/adhoc.jar" - > "$work/log" 2>&1 || return 1
	! PATH="$work/bin:$PATH" TAU_CODESIGN_TIMESTAMP=0 packaging/macos/sign-jar-natives.sh --verify "$work/adhoc.jar" >> "$work/log" 2>&1
}
check "a library signed ad hoc fails the check" adhoc_refused
cp "$work/natives.jar" "$work/nots.jar"
no_timestamp_refused() {
	PATH="$work/bin:$PATH" TAU_CODESIGN_TIMESTAMP=0 packaging/macos/sign-jar-natives.sh "$work/nots.jar" "Developer ID Application: Test" > "$work/log" 2>&1 || return 1
	! PATH="$work/bin:$PATH" packaging/macos/sign-jar-natives.sh --verify "$work/nots.jar" >> "$work/log" 2>&1
}
check "a library signed without a timestamp fails the check" no_timestamp_refused

# The Installers workflow's own rules, read from the file: the signing
# secrets keep their names, the jobs that can hold them build nothing from
# source and restore no cache, no password is ever an argument of a command,
# and a release tag without credentials stops the run. Each rule is also shown
# to catch a broken copy.
secret_names="APPLE_APP_PASSWORD APPLE_ID APPLE_TEAM_ID ARTIFACT_SIGNING_ACCOUNT ARTIFACT_SIGNING_ENDPOINT ARTIFACT_SIGNING_PROFILE AZURE_CLIENT_ID AZURE_CLIENT_SECRET AZURE_TENANT_ID MACOS_CERTIFICATE_P12 MACOS_CERTIFICATE_PASSWORD MACOS_SIGNING_IDENTITY WINDOWS_CERTIFICATE_PASSWORD WINDOWS_CERTIFICATE_PFX"
release_env="environment: \${{ startsWith(github.ref, 'refs/tags/v') && 'release' || '' }}"
# Each line of a workflow's jobs, prefixed with the job it belongs to.
job_lines() { awk '/^jobs:/ { j = 1; next } j && /^  [A-Za-z0-9_-]+:[[:space:]]*$/ { job = $1; sub(/:$/, "", job) } j && job != "" { print job "\t" $0 }' "$1"; }
workflow_rules() { # workflow file, then the scripts it runs
	local wf="$1" job problems=0
	shift
	[[ "$(grep -o 'secrets\.[A-Za-z0-9_]*' "$wf" | sed 's/^secrets\.//' | sort -u | paste -sd' ' -)" == "$secret_names" ]] \
		|| { echo "the secret names changed"; problems=1; }
	grep -E '^[[:space:]]+environment:' "$wf" | sed 's/^[[:space:]]*//' | grep -vxF "$release_env" \
		&& { echo "an environment other than release, for tags only"; problems=1; }
	for job in $(job_lines "$wf" | awk -F'\t' '$2 ~ /^[[:space:]]+environment:/ { print $1 }' | sort -u); do
		if job_lines "$wf" | awk -F'\t' -v j="$job" '$1 == j { print $2 }' | grep -nE 'install-covia|mvn |cache: maven|actions/cache|setup-maven'; then
			echo "job $job can hold secrets and builds from source or restores a cache"; problems=1
		fi
	done
	# shellcheck disable=SC2016 # the patterns are literal text
	if grep -nE -- '--password|[[:space:]]-P[[:space:]]+"?\$|[[:space:]]/p[[:space:]]+\$|(create|unlock)-keychain[[:space:]]+-p|[[:space:]]-k[[:space:]]+"?\$[A-Za-z_]*password' "$wf" "$@"; then
		echo "a password is an argument of a command"; problems=1
	fi
	for job in macos windows; do
		# Read whole, then matched: grep -q would stop reading early, and the
		# broken pipe fails the pipeline under pipefail.
		[[ "$(job_lines "$wf" | awk -F'\t' -v j="$job" '$1 == j { print $2 }')" == *'A release tag is signed'* ]] \
			|| { echo "job $job does not stop a release tag without credentials"; problems=1; }
	done
	return "$problems"
}
# The signing jobs set up their JDK through this action and pass it no cache, so
# it must bring none of its own, and build nothing.
jdk_action_rules() { # action file
	local problems=0
	[[ "$(grep -A2 '^  cache:' "$1" | grep -c "^    default: ''$")" == 1 ]] || { echo "the JDK action caches by default"; problems=1; }
	grep -nE 'mvn |actions/cache|cache: [^$]' "$1" && { echo "the JDK action builds or restores a cache"; problems=1; }
	return "$problems"
}
jdk_action=.github/actions/setup-jdk/action.yml
check "the JDK action brings no cache to a signing job" jdk_action_rules "$jdk_action"
for change in "s/default: ''/default: maven/" 's/cache: \${{ inputs.cache }}/cache: maven/'; do
	sed "$change" "$jdk_action" > "$work/broken-action.yml"
	if jdk_action_rules "$work/broken-action.yml" > "$work/log" 2>&1; then
		echo "FAIL the JDK action rules catch: $change"; failures=$((failures + 1))
	else
		echo "ok   the JDK action rules catch: $change"
	fi
done
pipeline_scripts=()
for f in packaging/*.sh packaging/macos/*.sh; do [[ "$f" == */release-test.sh ]] || pipeline_scripts+=("$f"); done
check "the Installers workflow keeps its rules" workflow_rules .github/workflows/installers.yml "${pipeline_scripts[@]}"
broken() { # what, sed script, the rule's complaint: a copy broken that way fails that rule
	local what="$1"
	sed "$2" .github/workflows/installers.yml > "$work/broken.yml"
	if workflow_rules "$work/broken.yml" > "$work/log" 2>&1 || ! grep -q "$3" "$work/log"; then
		echo "FAIL the workflow rules catch $what"; sed 's/^/     /' "$work/log"; failures=$((failures + 1))
	else
		echo "ok   the workflow rules catch $what"
	fi
}
broken "a renamed secret" 's/secrets\.APPLE_ID }}/secrets.APPLE_ID_NEW }}/' 'secret names changed'
broken "a Maven cache in a signing job" '/name: Install WiX/i\
      - uses: actions/setup-java@v6\
        with:\
          cache: maven
' 'job windows can hold secrets'
broken "a Maven build in a signing job" '/name: Build the msi/i\
      - run: mvn -B package
' 'job windows can hold secrets'
# shellcheck disable=SC2016 # literal text for sed
broken "a password on a command line" 's/xcrun notarytool "\$@"/xcrun notarytool "$@" --password "$APPLE_APP_PASSWORD"/' 'password is an argument'
broken "an environment for any ref" "s/&& 'release' || ''/\&\& 'release' || 'release'/" 'environment other than release'
broken "a tag that goes on unsigned" 's/A release tag is signed/Signing is skipped/' 'does not stop a release tag'

# Which tags may be released: a repository of its own with commits on and off
# qa, and a stand-in gh that knows which workflows passed on which commit, as
# lines "workflow commit [branch or tag]" in FAKE_RUNS.
mkdir -p "$work/checkbin"
cat > "$work/checkbin/gh" <<'EOF'
#!/usr/bin/env bash
[[ "$1 $2" == "run list" && -z "${FAKE_GH_FAILS:-}" ]] || exit 1
shift 2
while (( $# > 0 )); do
	case "$1" in
		--workflow) workflow="$2" ;;
		--commit) commit="$2" ;;
		--branch) branch="$2" ;;
		--status) [[ "$2" == success ]] || exit 1 ;;
	esac
	shift 2
done
grep -qE "^$workflow $commit${branch:+ $branch}( |\$)" "$FAKE_RUNS" && echo 1
exit 0
EOF
chmod +x "$work/checkbin/gh"
release_check="$PWD/packaging/release-check.sh"
repo="$work/repo"
g() { git -C "$repo" -c user.name=t -c user.email=t@example.invalid -c commit.gpgsign=false -c tag.gpgsign=false "$@"; }
git init -q "$repo"
for c in untested developed tested candidate; do g commit -q --allow-empty -m "$c"; g tag "at-$c"; done
g update-ref refs/remotes/origin/qa HEAD
g commit -q --allow-empty -m "develop moved on"; g tag at-develop
at() { g rev-parse "at-$1"; }
runs="$work/runs"
{
	echo "ci.yml $(at untested) qa"
	echo "ci.yml $(at developed) qa"; echo "platforms.yml $(at developed) develop"
	for c in tested candidate develop; do echo "ci.yml $(at "$c") qa"; echo "platforms.yml $(at "$c") qa"; done
	echo "installers.yml $(at candidate) v1.0.0-rc.2"
} > "$runs"
g tag v1.0.0-rc.1 at-tested
g tag -a -m "candidate 2" v1.0.0-rc.2 at-candidate
tag_check() { # where, tag
	g checkout -q --detach "at-$1" && (cd "$repo" && PATH="$work/checkbin:$PATH" FAKE_RUNS="$runs" "$release_check" "$2")
}
expect pass "a candidate tested on qa may be built" tag_check tested v1.0.0-rc.1
expect pass "a release of a candidate's commit may be built" tag_check candidate v1.0.0
expect fail "a commit Platforms has not passed on is refused" tag_check untested v1.0.0-rc.1
expect fail "a commit Platforms passed only on develop is refused" tag_check developed v1.0.0-rc.1
expect fail "a commit that is not on qa is refused" tag_check develop v1.0.0-rc.3
expect fail "a release whose candidate was never built is refused" tag_check tested v1.0.0
expect fail "another version's candidate does not count" tag_check candidate v1.0.1
expect fail "a tag that is not a version is refused by the check" tag_check tested v1.0
export FAKE_GH_FAILS=1
expect fail "no answer from GitHub is a refusal" tag_check tested v1.0.0-rc.1
unset FAKE_GH_FAILS
g update-ref -d refs/remotes/origin/qa
expect fail "with no qa branch, nothing is released" tag_check tested v1.0.0-rc.1

# And the workflows hold a tag to it: the check comes before the jar, on which
# every other job waits, and a push to qa runs Platforms.
tag_gate() { # installers workflow, platforms workflow
	[[ "$(job_lines "$1" | awk -F'\t' '$1 == "check" { print $2 }')" == *'packaging/release-check.sh "$GITHUB_REF_NAME"'* ]] || { echo "no tag check"; return 1; }
	[[ "$(job_lines "$1" | awk -F'\t' '$1 == "jar" { print $2 }')" == *'needs: check'* ]] || { echo "the jar does not wait for the tag check"; return 1; }
	local job
	for job in macos windows linux; do
		[[ "$(job_lines "$1" | awk -F'\t' -v j="$job" '$1 == j { print $2 }')" == *'needs: jar'* ]] || { echo "$job does not wait for the jar"; return 1; }
	done
	grep -qE '^ +branches: \[qa\]' "$2" || { echo "a push to qa does not run Platforms"; return 1; }
}
check "a tag is checked before anything is built" tag_gate .github/workflows/installers.yml .github/workflows/platforms.yml
sed 's/needs: check/needs: []/' .github/workflows/installers.yml > "$work/ungated.yml"
ungated_caught() { ! tag_gate "$work/ungated.yml" .github/workflows/platforms.yml > "$work/log"; }
check "a jar that does not wait for the check is caught" ungated_caught

if (( failures > 0 )); then
	echo "$failures check(s) failed"
	exit 1
fi
echo "All release checks passed"
