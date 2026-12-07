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

release_dir="$root/android/app/build/outputs/apk/release"
# Prefer the signed APK; fall back to the unsigned one (installable only after signing).
if [ -f "$release_dir/app-release.apk" ]; then
  cp "$release_dir/app-release.apk" "$dist/StarControl.apk"
elif [ -f "$release_dir/app-release-unsigned.apk" ]; then
  cp "$release_dir/app-release-unsigned.apk" "$dist/StarControl-unsigned.apk"
  echo "note: no keystore.properties found, so the APK is unsigned (see README, 发布 APK)" >&2
else
  echo "no release APK produced; did assembleRelease run?" >&2
  exit 1
fi

echo
echo "done:"
find "$dist" -type f | sed "s#^$root/##"
