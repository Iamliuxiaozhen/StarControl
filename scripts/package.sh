#!/usr/bin/env bash
# Builds release artifacts for both halves into dist/.
#   dist/StarControl-pc/   -> copy the two DLLs into <GTA V>/scripts/
#   dist/StarControl.apk   -> sideload onto the phone
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dist="$root/dist"

rm -rf "$dist"
mkdir -p "$dist/StarControl-pc"

echo "==> building PC script (Release, net48)"
dotnet build "$root/pc/StarControl.sln" -c Release --nologo -v minimal

cp "$root/pc/src/StarControl.Script/bin/Release/net48/StarControl.dll" "$dist/StarControl-pc/"
cp "$root/pc/src/StarControl.Script/bin/Release/net48/StarControl.Core.dll" "$dist/StarControl-pc/"
cp "$root/docs/StarControl.ini.example" "$dist/StarControl-pc/StarControl.ini"

echo "==> building Android APK (Release)"
(cd "$root/android" && ./gradlew assembleRelease --console=plain)

apk="$(find "$root/android/app/build/outputs/apk/release" -name '*.apk' | head -n 1)"
if [ -n "$apk" ]; then
  cp "$apk" "$dist/StarControl.apk"
else
  echo "no release APK produced; did assembleRelease run?" >&2
  exit 1
fi

echo
echo "done:"
find "$dist" -type f | sed "s#^$root/##"
