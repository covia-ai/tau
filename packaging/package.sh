#!/usr/bin/env bash
# Builds Tau's native installers from target/tau.jar with jlink and jpackage.
#
#   packaging/package.sh runtime          link the bundled Java runtime
#   packaging/package.sh cache            runtime, then Java's start-up cache (not Windows)
#   packaging/package.sh image            the application image, with that cache if it was made
#   packaging/package.sh installer TYPE   an installer from the image: dmg, msi or deb
#   packaging/package.sh appimage         an AppImage from the image (Linux)
#   packaging/package.sh all              every format this operating system builds
#
# Run from the repository root after `mvn package`, with a JDK 25 on PATH or
# in JAVA_HOME. Output goes to target/installer/. Signing is applied between
# `image` and `installer` by the CI workflow when its secrets are present;
# set TAU_MAC_SIGN_IDENTITY (and TAU_MAC_KEYCHAIN) to sign on macOS: the
# native libraries inside tau.jar, then the image through jpackage, then the
# dmg.
#
# `image` lays the character's art (character/ in this repository) in the
# application image beside tau.jar, where an installed Tau finds it
# (docs/CHARACTER.md). TAU_CHARACTER_PACK names another pack (a directory
# holding character.json and its images) to lay there instead.
set -euo pipefail

cd "$(dirname "$0")/.."

APP_NAME="Tau"
PACKAGE_NAME="tau"
VENDOR="Covia"
BUNDLE_ID="ai.covia.tau"
DESCRIPTION="Your own agent, on your own machine, under your own identity."
COPYRIGHT="Copyright (c) Covia. Eclipse Public License 2.0."
# Fixed so a newer MSI replaces an older one instead of installing beside it.
WIN_UPGRADE_UUID="8F6DA7FA-9EEC-48D5-B2FC-5F50E16675D3"
JAVA_OPTIONS="--enable-native-access=ALL-UNNAMED"
# Java's start-up cache, beside tau.jar in the image (tau.Relaunch names it too).
CACHE="tau.aot"
# The date every copy of tau.jar is given, in UTC: the cache is refused with a jar of another date.
JAR_DATE="202601010000.00"

OUT="target/installer"
WORK="target/jpackage"
RUNTIME="$WORK/runtime"
ICONS="src/main/resources/icons/tau"

case "$(uname -s)" in
	Darwin) OS=mac ;;
	Linux) OS=linux ;;
	MINGW*|MSYS*|CYGWIN*) OS=windows ;;
	*) echo "Unsupported operating system: $(uname -s)" >&2; exit 1 ;;
esac

if [[ -n "${JAVA_HOME:-}" ]]; then
	if [[ "$OS" == windows ]]; then
		BIN="$(cygpath -u "$JAVA_HOME")/bin/"
	else
		BIN="$JAVA_HOME/bin/"
	fi
else
	BIN=""
fi

# The version installers carry: numeric only, so 1.0.0-SNAPSHOT and
# 1.0.0-beta.2 become 1.0.0. macOS refuses a first number of 0, so there a
# 0.x version would be shown as 1.x; elsewhere the plain version is used.
# TAU_APP_VERSION overrides both. The version Tau reports in About comes from
# the jar (tau.BuildInfo), not from this.
pom_version() {
	sed -n '/<artifactId>tau<\/artifactId>/,/<\/version>/s:.*<version>\(.*\)</version>.*:\1:p' pom.xml | head -1
}
app_version() {
	if [[ -n "${TAU_APP_VERSION:-}" ]]; then
		echo "$TAU_APP_VERSION"
		return
	fi
	local v
	v="$(pom_version)"
	v="${v%%-*}"
	if [[ "$OS" == mac && "${v%%.*}" == 0 ]]; then
		echo "1.${v#0.}"
	else
		echo "$v"
	fi
}

image_dir() {
	case "$OS" in
		mac) echo "$WORK/image/$APP_NAME.app" ;;
		*) echo "$WORK/image/$APP_NAME" ;;
	esac
}

icon() {
	mkdir -p "$WORK"
	case "$OS" in
		mac)
			local set="$WORK/$PACKAGE_NAME.iconset"
			rm -rf "$set"
			mkdir -p "$set"
			for s in 16 32 128 256 512; do
				cp "$ICONS/tau-$s.png" "$set/icon_${s}x${s}.png"
			done
			cp "$ICONS/tau-32.png" "$set/icon_16x16@2x.png"
			cp "$ICONS/tau-64.png" "$set/icon_32x32@2x.png"
			cp "$ICONS/tau-256.png" "$set/icon_128x128@2x.png"
			cp "$ICONS/tau-512.png" "$set/icon_256x256@2x.png"
			cp "$ICONS/tau-1024.png" "$set/icon_512x512@2x.png"
			iconutil -c icns "$set" -o "$WORK/$PACKAGE_NAME.icns"
			echo "$WORK/$PACKAGE_NAME.icns"
			;;
		windows)
			"${BIN}java" packaging/MakeIco.java "$WORK/$PACKAGE_NAME.ico" \
				"$ICONS/tau-16.png" "$ICONS/tau-32.png" "$ICONS/tau-48.png" \
				"$ICONS/tau-64.png" "$ICONS/tau-128.png" "$ICONS/tau-256.png"
			echo "$WORK/$PACKAGE_NAME.ico"
			;;
		linux)
			echo "$ICONS/tau-256.png"
			;;
	esac
}

runtime() {
	[[ -f target/tau.jar ]] || { echo "target/tau.jar is missing: run mvn package first" >&2; exit 1; }
	local modules
	modules="$(tr -d '\r' < packaging/runtime-modules.txt | grep -v '^[[:space:]]*#' | grep -v '^[[:space:]]*$' | paste -sd, -)"
	rm -rf "$RUNTIME"
	mkdir -p "$WORK"
	# Native commands are kept: Tau restarts itself with the runtime's own
	# bin/java (tau.Relaunch), which jpackage's default runtime strips.
	"${BIN}jlink" \
		--add-modules "$modules" \
		--strip-debug \
		--no-man-pages \
		--no-header-files \
		--compress zip-6 \
		--output "$RUNTIME"
	echo "Runtime: $RUNTIME ($(du -sh "$RUNTIME" | cut -f1))"
}

image() {
	# A cache from an earlier build goes, and its runtime with it: every jar has one date, so Java may not tell.
	if [[ ! -f "$WORK/$CACHE" || "$(made_from)" != "$(cat "$WORK/$CACHE.from" 2>/dev/null)" ]]; then
		rm -f "$WORK/$CACHE" "$WORK/$CACHE.from"
		runtime
	fi
	local input="$WORK/input"
	rm -rf "$input" "$WORK/image"
	mkdir -p "$input" "$WORK/image"
	cp target/tau.jar "$input/"
	bundle_character "$input"
	# jpackage signs the bundle's own files, not what a jar carries: the
	# notary service looks inside jars too.
	if [[ "$OS" == mac && -n "${TAU_MAC_SIGN_IDENTITY:-}" ]]; then
		packaging/macos/sign-jar-natives.sh "$input/tau.jar" "$TAU_MAC_SIGN_IDENTITY" "${TAU_MAC_KEYCHAIN:-}"
	fi

	local java_options=(--java-options "$JAVA_OPTIONS")
	if [[ -f "$WORK/$CACHE" ]]; then
		if cmp -s target/tau.jar "$input/tau.jar"; then
			cp "$WORK/$CACHE" "$input/"
			java_options+=(--java-options "-XX:AOTCache=\$APPDIR/$CACHE" --java-options "-Xlog:aot=off")
		else
			echo "Signing changed tau.jar, so the image goes without the start-up cache"
		fi
	fi

	local args=(
		--type app-image
		--name "$APP_NAME"
		--app-version "$(app_version)"
		--vendor "$VENDOR"
		--description "$DESCRIPTION"
		--copyright "$COPYRIGHT"
		--input "$input"
		--main-jar tau.jar
		--main-class tau.Main
		"${java_options[@]}"
		--runtime-image "$RUNTIME"
		--icon "$(icon)"
		--dest "$WORK/image"
	)
	if [[ "$OS" == mac ]]; then
		args+=(--mac-package-identifier "$BUNDLE_ID" --mac-package-name "$APP_NAME" --mac-app-category public.app-category.productivity)
		if [[ -n "${TAU_MAC_SIGN_IDENTITY:-}" ]]; then
			args+=(--mac-sign --mac-signing-key-user-name "$TAU_MAC_SIGN_IDENTITY" --mac-entitlements packaging/macos/entitlements.plist)
			[[ -n "${TAU_MAC_KEYCHAIN:-}" ]] && args+=(--mac-signing-keychain "$TAU_MAC_KEYCHAIN")
		fi
	fi
	"${BIN}jpackage" "${args[@]}"
	date_jar "$(image_dir)"
	local index
	index="$(find "$(image_dir)" -path '*/character/character.json' | head -1)"
	[[ -n "$index" ]] || { echo "The character pack is missing from the image" >&2; exit 1; }
	echo "Character pack: $(dirname "$index")"
	echo "Image: $(image_dir)"
}

# Gives the tau.jar under a directory its date again: jpackage gives whatever it copies a new one.
date_jar() {
	find "$1" -name tau.jar -exec env TZ=UTC touch -t "$JAR_DATE" {} +
}

# What a start-up cache and its runtime are made from.
made_from() {
	cksum target/tau.jar packaging/runtime-modules.txt
	"${BIN}java" -XshowSettings:properties -version 2>&1 | grep 'java.vm.version'
}

# Runs the jar's self-test once with the bundled runtime, which writes down the
# classes Tau starts with, so an installed Tau need not read them from the jar
# again: a start takes about 40% less time. Java uses the cache only with the
# runtime, options and jar (its size and date) that made it, and otherwise
# starts as it would without one, so every copy of the jar is given one date.
#
# A command of its own because it runs tau.jar: a workflow calls it before any
# signing certificate is there. A signed macOS build then goes without, since
# signing the libraries inside the jar changes it, and so does Windows, where
# the msi does not keep the date.
start_up_cache() {
	[[ "$OS" != windows ]] || { echo "No start-up cache on Windows"; return 0; }
	[[ -z "${TAU_MAC_SIGN_IDENTITY:-}" ]] || { echo "Make the start-up cache before there is a signing identity" >&2; exit 1; }
	rm -f "$WORK/$CACHE" "$WORK/$CACHE.from"
	runtime
	local dir="$WORK/start-up"
	rm -rf "$dir"
	mkdir -p "$dir"
	cp target/tau.jar "$dir/"
	date_jar "$dir"
	env -u JAVA_TOOL_OPTIONS -u _JAVA_OPTIONS -u JDK_JAVA_OPTIONS "$RUNTIME/bin/java" \
		"-XX:AOTCacheOutput=$WORK/$CACHE" "$JAVA_OPTIONS" -cp "$dir/tau.jar" tau.Main --self-test "$dir/data"
	rm -rf "$dir"
	[[ -f "$WORK/$CACHE" ]] || { echo "Java wrote no start-up cache" >&2; exit 1; }
	made_from > "$WORK/$CACHE.from"
	echo "Start-up cache: $(du -h "$WORK/$CACHE" | cut -f1)"
}

# Copies the character pack, this repository's or the one TAU_CHARACTER_PACK
# names, its index and images only, into a character/ directory of the
# image's input, so it lands beside tau.jar.
bundle_character() {
	local pack="${TAU_CHARACTER_PACK:-character}"
	[[ -f "$pack/character.json" ]] || { echo "No character pack at $pack: it has no character.json" >&2; exit 1; }
	mkdir -p "$1/character"
	cp "$pack/character.json" "$1/character/"
	find "$pack" -maxdepth 1 -type f -name '*.png' -exec cp {} "$1/character/" \;
	echo "Character pack bundled from $pack ($(find "$1/character" -type f | wc -l | tr -d ' ') files)"
}

installer() {
	local type="$1"
	local img
	img="$(image_dir)"
	[[ -d "$img" ]] || { echo "No application image at $img: run '$0 image' first" >&2; exit 1; }
	mkdir -p "$OUT"
	local args=(
		--type "$type"
		--name "$APP_NAME"
		--app-version "$(app_version)"
		--vendor "$VENDOR"
		--description "$DESCRIPTION"
		--copyright "$COPYRIGHT"
		--app-image "$img"
		--dest "$OUT"
	)
	case "$type" in
		dmg)
			args+=(--mac-package-identifier "$BUNDLE_ID" --mac-package-name "$APP_NAME")
			if [[ -n "${TAU_MAC_SIGN_IDENTITY:-}" ]]; then
				args+=(--mac-sign --mac-signing-key-user-name "$TAU_MAC_SIGN_IDENTITY")
				[[ -n "${TAU_MAC_KEYCHAIN:-}" ]] && args+=(--mac-signing-keychain "$TAU_MAC_KEYCHAIN")
			fi
			;;
		msi)
			# The licence is shown by the MSI and recorded with the deb. A dmg
			# licence prompt would block scripted mounting, so the dmg has none.
			args+=(--license-file LICENSE --win-upgrade-uuid "$WIN_UPGRADE_UUID" --win-menu --win-menu-group "$APP_NAME" --win-shortcut --win-dir-chooser)
			;;
		deb)
			args+=(--license-file LICENSE --linux-package-name "$PACKAGE_NAME" --linux-app-category utils --linux-menu-group "Utility;Network;"
				--linux-shortcut --resource-dir packaging/linux/deb)
			;;
		*) echo "Unknown installer type: $type" >&2; exit 1 ;;
	esac
	"${BIN}jpackage" "${args[@]}"
	rename_output "$type"
	if [[ "$type" == deb ]]; then
		date_deb_jar "$OUT/$PACKAGE_NAME-$(pom_version)-$OS-$(arch_label).deb"
	fi
	if [[ "$type" == dmg ]]; then
		local dmg
		dmg="$OUT/$PACKAGE_NAME-$(pom_version)-$OS-$(arch_label).dmg"
		dmg_applications_link "$dmg"
		sign_dmg "$dmg"
	fi
	return 0
}

# Packs a deb again with the date its start-up cache expects on tau.jar.
date_deb_jar() {
	local dir="$WORK/deb"
	rm -rf "$dir"
	dpkg-deb -R "$1" "$dir"
	date_jar "$dir"
	dpkg-deb --root-owner-group -b "$dir" "$1" >/dev/null
	rm -rf "$dir"
}

# Signs the finished dmg. Adding the Applications shortcut rewrites the disk
# image, which drops any signature jpackage gave it, so this comes last.
sign_dmg() {
	[[ -n "${TAU_MAC_SIGN_IDENTITY:-}" ]] || return 0
	local args=(--force --sign "$TAU_MAC_SIGN_IDENTITY")
	[[ "${TAU_CODESIGN_TIMESTAMP:-1}" == 0 ]] || args+=(--timestamp)
	[[ -n "${TAU_MAC_KEYCHAIN:-}" ]] && args+=(--keychain "$TAU_MAC_KEYCHAIN")
	codesign "${args[@]}" "$1"
	codesign --verify --strict "$1"
	echo "Signed: $1"
}

# Puts the Applications shortcut beside Tau.app in the dmg, so it installs by
# a drag. jpackage lays the window out through Finder automation, which fails
# quietly where the build may not drive Finder (CI, a fresh account), leaving
# no shortcut; the link is added here either way, and the step checks itself.
dmg_applications_link() {
	local dmg="$1" rw mnt
	rw="$WORK/tau-rw.dmg"
	mnt="$(mktemp -d "${TMPDIR:-/tmp}/tau-dmg.XXXXXX")"
	rm -f "$rw"
	hdiutil convert "$dmg" -format UDRW -o "$rw" -quiet
	hdiutil attach "$rw" -nobrowse -noautoopen -mountpoint "$mnt" -quiet
	[[ -e "$mnt/Applications" ]] || ln -s /Applications "$mnt/Applications"
	date_jar "$mnt/$APP_NAME.app"
	local ok=0
	[[ -e "$mnt/Applications" || -L "$mnt/Applications" ]] && ok=1
	detach "$mnt"
	rmdir "$mnt" 2>/dev/null || true
	[[ "$ok" == 1 ]] || { echo "Could not add the Applications shortcut to $dmg" >&2; exit 1; }
	rm -f "$dmg"
	hdiutil convert "$rw" -format UDZO -imagekey zlib-level=9 -o "$dmg" -quiet
	rm -f "$rw"
	echo "Applications shortcut added to $dmg"
}

# Unmounts a disk image. Spotlight or Finder can hold a fresh volume for a
# moment, so detach reports it busy; try again, and force it as a last resort.
detach() {
	local tries
	for tries in 1 2 3 4 5; do
		hdiutil detach "$1" -quiet 2>/dev/null && return 0
		sleep "$tries"
	done
	hdiutil detach "$1" -force -quiet
}

# This machine's architecture as installer names give it: x64 or arm64.
# The architecture the installer is for: the JDK's, since its runtime is the one
# bundled. uname would mislead where the shell is emulated (Git Bash is x64 on
# Windows on Arm, and so is a shell under Rosetta on an Apple silicon Mac).
arch_label() {
	local arch
	arch="$("${BIN}java" -XshowSettings:properties -version 2>&1 | sed -n 's/^ *os\.arch = //p' | tr -d '\r')"
	case "${arch:-$(uname -m)}" in
		x86_64|amd64) echo x64 ;;
		arm64|aarch64) echo arm64 ;;
		*) echo "${arch:-$(uname -m)}" ;;
	esac
}

# Names each installer for its platform and architecture, so the files from
# every CI job can sit side by side in one release.
rename_output() {
	local type="$1" arch file
	arch="$(arch_label)"
	# jpackage names its output differently per type; take the newest.
	# shellcheck disable=SC2012
	file="$(ls -t "$OUT"/*."$type" | head -1)"
	local target
	target="$OUT/$PACKAGE_NAME-$(pom_version)-$OS-$arch.$type"
	[[ "$file" == "$target" ]] || mv -f "$file" "$target"
	echo "Installer: $target"
}

# An AppImage is the application image plus an AppRun entry point and a
# desktop file, squashed by appimagetool (APPIMAGETOOL, or on PATH).
appimage() {
	[[ "$OS" == linux ]] || { echo "AppImages are built on Linux" >&2; exit 1; }
	local img tool appdir arch
	img="$(image_dir)"
	[[ -d "$img" ]] || { echo "No application image at $img: run '$0 image' first" >&2; exit 1; }
	tool="${APPIMAGETOOL:-appimagetool}"
	appdir="$WORK/$APP_NAME.AppDir"
	rm -rf "$appdir"
	mkdir -p "$appdir/usr" "$OUT"
	cp -a "$img/." "$appdir/usr/"
	cp packaging/linux/tau.desktop "$appdir/$PACKAGE_NAME.desktop"
	cp "$ICONS/tau-256.png" "$appdir/$PACKAGE_NAME.png"
	ln -s "$PACKAGE_NAME.png" "$appdir/.DirIcon"
	cat > "$appdir/AppRun" <<-'EOF'
	#!/bin/sh
	HERE="$(dirname "$(readlink -f "$0")")"
	exec "$HERE/usr/bin/Tau" "$@"
	EOF
	chmod +x "$appdir/AppRun"
	# appimagetool names the architecture as uname does (x86_64, aarch64).
	arch="$(uname -m)"
	local target
	target="$OUT/$PACKAGE_NAME-$(pom_version)-linux-$(arch_label).AppImage"
	ARCH="$arch" "$tool" --no-appstream "$appdir" "$target"
	echo "Installer: $target"
}

case "${1:-}" in
	runtime) runtime ;;
	cache) start_up_cache ;;
	image) image ;;
	installer) installer "${2:?installer type: dmg, msi or deb}" ;;
	appimage) appimage ;;
	all)
		[[ -n "${TAU_MAC_SIGN_IDENTITY:-}" ]] || start_up_cache
		image
		case "$OS" in
			mac) installer dmg ;;
			windows) installer msi ;;
			linux) installer deb; appimage ;;
		esac
		;;
	*) sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
