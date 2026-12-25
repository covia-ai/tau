#!/usr/bin/env bash
# The record of which Tau, Covia and Convex a build was made from, and the rule a
# release tag holds it to. The Installers workflow's jar job writes the
# record beside tau.jar; packaging/release.sh checks it and puts it in the
# release notes.
#
#   packaging/covia-record.sh write FILE VERSION COVIA_COMMIT CONVEX_COMMIT TAU_COMMIT
#   packaging/covia-record.sh check-version VERSION [COVIA_COMMIT]
#   packaging/covia-record.sh check FILE
#   packaging/covia-record.sh notes FILE
#
# A release tag is built on a released Covia. A SNAPSHOT Covia (built from a
# branch of its repository at run time) is refused unless
# ALLOW_SNAPSHOT_COVIA=true, the Installers workflow's explicit input, and
# even then only when the run was told which commit to build, so that it is the
# one that was tested, and only with that commit on record.
set -euo pipefail

die() { echo "::error::$*" >&2; exit 1; }

snapshot_allowed() { [[ "${ALLOW_SNAPSHOT_COVIA:-}" == true || "${ALLOW_SNAPSHOT_COVIA:-}" == 1 ]]; }

check_version() {
	local version="$1"
	[[ -n "$version" ]] || die "No Covia version on record"
	if [[ "$version" == *-SNAPSHOT ]] && ! snapshot_allowed; then
		die "Covia $version is a SNAPSHOT: a release tag is built on a released Covia. To release on it anyway, run the Installers workflow by hand on the tag with allow-snapshot-covia and covia-commit set."
	fi
	return 0
}

# One value from the record, by key.
value() { sed -n "s/^$2=//p" "$1" | tr -d '\r' | head -1; }

is_commit() { [[ "$1" =~ ^[0-9a-f]{40}$ ]]; }

case "${1:-}" in
	write)
		file="${2:?usage: covia-record.sh write FILE VERSION COVIA_COMMIT CONVEX_COMMIT TAU_COMMIT}"
		{
			echo "tau.commit=${6:-}"
			echo "covia.version=${3:-}"
			echo "covia.commit=${4:-}"
			echo "convex.commit=${5:-}"
		} > "$file"
		cat "$file"
		;;
	check-version)
		check_version "${2:-}"
		if [[ "${2:-}" == *-SNAPSHOT ]]; then
			is_commit "${3:-}" || die "Covia ${2} is a SNAPSHOT: give covia-commit the full id of the Covia commit that Platforms tested, from that run's summary"
		fi
		echo "Covia ${2}: allowed"
		;;
	check)
		file="${2:?usage: covia-record.sh check FILE}"
		[[ -f "$file" ]] || die "No record of the Covia this build was made against ($file)"
		version="$(value "$file" covia.version)"
		check_version "$version"
		if [[ "$version" == *-SNAPSHOT ]]; then
			is_commit "$(value "$file" covia.commit)" || die "Covia $version was built with no commit on record"
		fi
		echo "Covia $version: allowed"
		;;
	notes)
		file="${2:?usage: covia-record.sh notes FILE}"
		version="$(value "$file" covia.version)"
		covia="$(value "$file" covia.commit)"
		convex="$(value "$file" convex.commit)"
		tau="$(value "$file" tau.commit)"
		echo "## Built with"
		echo
		if is_commit "$tau"; then
			echo "Tau from covia-ai/tau at \`$tau\`."
		fi
		if [[ "$version" == *-SNAPSHOT ]]; then
			echo "Covia $version, an unreleased version, built from covia-ai/covia at \`$covia\`."
			if is_commit "$convex"; then
				echo "Convex, where that Covia names an unreleased version, from Convex-Dev/convex at \`$convex\`."
			fi
		else
			echo "Covia $version."
		fi
		;;
	*) sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
