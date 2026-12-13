#!/usr/bin/env bash
# Sets Tau's version in pom.xml, as a release tag names it: v1.0.0 makes
# 1.0.0 and v1.0.0-beta.2 makes 1.0.0-beta.2. The Installers workflow runs it
# on a tag, so the jar, About and the installers' file names all carry the
# tag's version. Only Tau's own <version>, the first after its artifactId.
set -euo pipefail
version="${1:?usage: packaging/set-version.sh <version>}"
if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]]; then
	echo "Not a version: $version (expected 1.0.0 or 1.0.0-beta.1)" >&2
	exit 1
fi
cd "$(dirname "$0")/.."
TAU_VERSION="$version" perl -0pi -e 's{(<artifactId>tau</artifactId>\s*<version>)[^<]*(</version>)}{$1$ENV{TAU_VERSION}$2}' pom.xml
grep -q "<version>$version</version>" pom.xml || { echo "pom.xml was not changed" >&2; exit 1; }
echo "Tau version: $version"
