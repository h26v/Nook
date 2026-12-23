#!/usr/bin/env bash
# Prepares an Android app update for the server's release folder.
#
#   tools/publish-release.sh ../android/app/build/outputs/apk/release releases
#
# The first folder is where Gradle put the APK: its output-metadata.json has the version. The second one gets
# nook-<versionCode>.apk and latest.json. latest.json is replaced last, so the server never offers half a file.
set -euo pipefail

from=${1:?folder with app-release.apk and output-metadata.json}
to=${2:?release folder}
field() { sed -n "s/.*\"$1\": *\"\{0,1\}\([^\",]*\)\"\{0,1\},\{0,1\}.*/\1/p" "$from/output-metadata.json" | head -1; }

code=$(field versionCode)
name=$(field versionName)
apk="$from/$(field outputFile)"
[[ $code =~ ^[0-9]+$ && -n $name && -f $apk ]] || { echo "No release build in $from" >&2; exit 1; }
# Everyone would update to an app that cannot reach the real server.
[[ $name != *dev ]] || { echo "$name is a development build: build with -Pnook.backend=remote and the real nook.serverUrl" >&2; exit 1; }

mkdir -p "$to"
file="nook-$code.apk"
cp "$apk" "$to/$file"
sha=$(sha256sum "$to/$file" | cut -d' ' -f1)
printf '{"versionCode":%s,"versionName":"%s","file":"%s","sha256":"%s"}\n' "$code" "$name" "$file" "$sha" > "$to/latest.json.tmp"
mv "$to/latest.json.tmp" "$to/latest.json"
echo "Version $name ($code) is in $to"
