#!/usr/bin/env bash
# Makes a release of this fork, in two steps:
#   scripts/release.sh build     tests, then builds and checks the signed APK (nothing leaves this computer)
#   scripts/release.sh publish   tags that build's commit, pushes the tag and creates the GitHub release
#
# First set versionName and versionCode in app/build.gradle, give that version a section in
# CHANGELOG.md, and merge to master. Needs keystore.properties (see app/build.gradle).
set -euo pipefail
cd "$(dirname "$0")/.."

repo=mstewart14/phonetrack-android
version=$(sed -nE 's/^ *versionName = "(.*)"/\1/p' app/build.gradle)
code=$(sed -nE 's/^ *versionCode = ([0-9]+)/\1/p' app/build.gradle)
tag=v$version
out=build/release
apk=$out/phonetrack-$version.apk

fail() { echo "release: $*" >&2; exit 1; }

# this version's section of the change log
notes() {
    awk -v v="$version" '/^## /{ on = ($2 == v); next } on' CHANGELOG.md
}

checks() {
    [ -f keystore.properties ] || fail "no keystore.properties to sign with"
    [ -z "$(git status --porcelain)" ] || fail "there are uncommitted changes"
    git fetch -q --tags origin
    [ "$(git rev-parse HEAD)" = "$(git rev-parse origin/master)" ] || fail "not at origin/master"
    [ -z "$(git tag -l "$tag")" ] || fail "$tag exists already"
    notes | grep -q '[^[:space:]]' || fail "CHANGELOG.md has no section for $version"
}

case "${1:-}" in
build)
    checks
    rm -rf "$out"
    # one at a time, with the daemon stopped in between: together they need a lot of memory
    for task in lintDevDebug testDevDebugUnitTest assembleForkRelease; do
        ./gradlew --console=plain "$task"
        ./gradlew --stop
    done
    mkdir -p "$out"
    cp app/build/outputs/apk/fork/release/app-fork-release.apk "$apk"
    sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
    tools=$(ls -d "$sdk"/build-tools/* | sort -V | tail -1)
    "$tools/apksigner" verify --print-certs "$apk" | grep 'SHA-256 digest'
    "$tools/aapt2" dump badging "$apk" | grep "^package: name='ca.stewartclan.phonetrack' versionCode='$code' versionName='$version'" \
        || fail "the APK isn't $version ($code)"
    if "$tools/aapt2" dump badging "$apk" | grep -q application-debuggable; then fail "the APK is debuggable"; fi
    (cd "$out" && sha256sum "$(basename "$apk")" > SHA256SUMS)
    git rev-parse HEAD > "$out/commit"
    cat "$out/SHA256SUMS"
    ;;
publish)
    checks
    [ -f "$apk" ] && [ "$(cat "$out/commit")" = "$(git rev-parse HEAD)" ] || fail "run 'build' at this commit first"
    (cd "$out" && sha256sum -c --quiet SHA256SUMS)
    notes > "$out/notes.md"
    git tag -a "$tag" -m "PhoneTrack $version"
    git push origin "$tag"
    gh release create "$tag" -R "$repo" --verify-tag --title "PhoneTrack $version" --notes-file "$out/notes.md" "$apk" "$out/SHA256SUMS"
    ;;
*)
    sed -n '2,7s/^# \{0,1\}//p' "$0"
    exit 1
    ;;
esac
