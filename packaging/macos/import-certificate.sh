#!/usr/bin/env bash
# Imports the Developer ID certificate into a keychain of its own for one
# run, and checks the signing identity is in it.
#
#   packaging/macos/import-certificate.sh KEYCHAIN [--add-to-search-list]
#
# Environment:
#   MACOS_CERTIFICATE_P12        the certificate and its key, base64
#   MACOS_CERTIFICATE_PASSWORD   the P12's password
#   MACOS_SIGNING_IDENTITY       the identity's name, as codesign takes it
#
# No password is ever an argument of a command: the P12's password and the keychain's own (random, made here, never
# stored) reach `security` on its standard input. The decoded P12 lives in a
# folder only this user can read and is removed on exit. --add-to-search-list
# puts the keychain first in the user's search list, as jpackage needs on CI;
# leave it out to try the import by hand. Remove the keychain afterwards with
# `security delete-keychain KEYCHAIN`.
set -euo pipefail

keychain="${1:?usage: import-certificate.sh KEYCHAIN [--add-to-search-list]}"
: "${MACOS_CERTIFICATE_P12:?MACOS_CERTIFICATE_P12 is not set}"
: "${MACOS_CERTIFICATE_PASSWORD:?MACOS_CERTIFICATE_PASSWORD is not set}"
: "${MACOS_SIGNING_IDENTITY:?MACOS_SIGNING_IDENTITY is not set}"

umask 077
work="$(mktemp -d "${TMPDIR:-/tmp}/tau-certificate.XXXXXX")"
trap 'rm -rf "$work"' EXIT

# printf is a shell builtin, so these passwords are never on a command line.
keychain_password="$(openssl rand -hex 24)"
printf '%s\n%s\n' "$keychain_password" "$keychain_password" | security create-keychain "$keychain" >/dev/null
security set-keychain-settings -lut 21600 "$keychain"
printf '%s\n' "$keychain_password" | security unlock-keychain "$keychain" >/dev/null

printf '%s' "$MACOS_CERTIFICATE_P12" | base64 --decode > "$work/certificate.p12"
printf '%s\n' "$MACOS_CERTIFICATE_PASSWORD" \
	| security import "$work/certificate.p12" -k "$keychain" -f pkcs12 -T /usr/bin/codesign -T /usr/bin/security >/dev/null
rm -f "$work/certificate.p12"
printf '%s\n' "$keychain_password" \
	| security set-key-partition-list -S apple-tool:,apple: -s "$keychain" >/dev/null 2>&1
unset keychain_password

if [[ "${2:-}" == --add-to-search-list ]]; then
	existing=()
	while IFS= read -r line; do existing+=("$line"); done < <(security list-keychains -d user | tr -d '" ')
	security list-keychains -d user -s "$keychain" "${existing[@]}"
fi

identities="$(security find-identity -p codesigning "$keychain")"
if ! grep -qF -- "$MACOS_SIGNING_IDENTITY" <<< "$identities"; then
	echo "::error::The certificate holds no code-signing identity named by MACOS_SIGNING_IDENTITY" >&2
	exit 1
fi
echo "Signing identity imported into $keychain"
