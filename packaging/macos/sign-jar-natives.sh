#!/usr/bin/env bash
# Signs the macOS native libraries packed inside a jar, or checks they are
# signed. Apple's notary service looks inside the jars of an app, and refuses
# a Mach-O binary there that is unsigned or signed without a timestamp and the
# hardened runtime; jpackage signs only the files of the bundle itself.
#
#   packaging/macos/sign-jar-natives.sh JAR IDENTITY [KEYCHAIN]   sign them in place
#   packaging/macos/sign-jar-natives.sh --verify JAR              check every one is signed
#
# A Mach-O binary is found by its first bytes, whatever its name (.dylib,
# .jnilib or none); class files, which share the universal binary's magic
# number, are skipped. Every other entry is left as it was, and the jar's list
# of entries is checked to be unchanged. TAU_CODESIGN_TIMESTAMP=0 leaves out
# the secure timestamp, for a trial with a local or ad hoc identity; notarised
# builds need it.
set -euo pipefail

die() { echo "::error::$*" >&2; exit 1; }

verify=0
if [[ "${1:-}" == --verify ]]; then
	verify=1
	shift
fi
jar="${1:?usage: sign-jar-natives.sh JAR IDENTITY [KEYCHAIN] | --verify JAR}"
[[ -f "$jar" ]] || die "No jar at $jar"
jar="$(cd "$(dirname "$jar")" && pwd)/$(basename "$jar")"
if [[ "$verify" == 0 ]]; then
	identity="${2:?usage: sign-jar-natives.sh JAR IDENTITY [KEYCHAIN]}"
	keychain="${3:-}"
fi

work="$(mktemp -d "${TMPDIR:-/tmp}/tau-jar-natives.XXXXXX")"
trap 'rm -rf "$work"' EXIT

# Every entry but the class files, then those that are Mach-O. The search skips
# class files too: some builds of unzip match -x only at the jar's top level.
unzip -q "$jar" -x '*.class' -d "$work/x"
natives=()
while IFS= read -r -d '' f; do
	case "$(head -c 4 "$f" | od -An -tx1 | tr -d ' \n')" in
		cffaedfe | feedfacf | cefaedfe | feedface | cafebabe | bebafeca) natives+=("${f#"$work/x/"}") ;;
	esac
done < <(find "$work/x" -type f ! -name '*.class' -print0)
(( ${#natives[@]} > 0 )) || { echo "No macOS native libraries in $(basename "$jar")"; exit 0; }

if [[ "$verify" == 1 ]]; then
	bad=0
	for n in "${natives[@]}"; do
		# Signed, by an identity rather than ad hoc (as a linker leaves some
		# arm64 libraries), with the hardened runtime and, unless left out on
		# purpose, a secure timestamp.
		details="$(codesign -dvv "$work/x/$n" 2>&1 || true)"
		why=""
		if ! codesign --verify --strict "$work/x/$n" 2>/dev/null; then why="not signed"
		elif grep -q '^Signature=adhoc' <<< "$details"; then why="signed ad hoc only"
		elif ! grep -q '^CodeDirectory .*(runtime)' <<< "$details"; then why="signed without the hardened runtime"
		elif [[ "${TAU_CODESIGN_TIMESTAMP:-1}" != 0 ]] && ! grep -q '^Timestamp=' <<< "$details"; then why="signed without a secure timestamp"
		fi
		if [[ -z "$why" ]]; then
			echo "Signed:   $n"
		else
			echo "::error::$n in $(basename "$jar") is $why" >&2
			bad=1
		fi
	done
	exit "$bad"
fi

args=(--force --options runtime --sign "$identity")
[[ "${TAU_CODESIGN_TIMESTAMP:-1}" == 0 ]] || args+=(--timestamp)
[[ -n "$keychain" ]] && args+=(--keychain "$keychain")
for n in "${natives[@]}"; do
	codesign "${args[@]}" "$work/x/$n"
	codesign --verify --strict "$work/x/$n" || die "$n did not verify after signing"
done

before="$(unzip -Z1 "$jar" | sort)"
(cd "$work/x" && zip -q "$jar" "${natives[@]}")
[[ "$(unzip -Z1 "$jar" | sort)" == "$before" ]] || die "Signing changed the entries of $(basename "$jar")"
echo "${#natives[@]} native libraries signed in $(basename "$jar")"
