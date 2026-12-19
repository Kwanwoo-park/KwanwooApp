#!/bin/bash
# Local packaging never uses a developer identity, uploads a file, or embeds a profile.
set -euo pipefail
cd "$(dirname "$0")"
mode=${1:-local}
case "$mode" in
    local) ;;
    signed|notarize)
        : "${DEVELOPER_ID_APPLICATION:?Set the Developer ID Application identity}"
        if [[ $mode == notarize ]]; then : "${NOTARY_PROFILE:?Set the notarytool keychain profile}"; fi
        ;;
    *) echo 'Usage: ./package-app.sh [local|signed|notarize]' >&2; exit 2 ;;
esac
app="build/Kwanwoo Chat.app"
codesign --verify --strict --deep "$app"
version=$(plutil -extract CFBundleShortVersionString raw "$app/Contents/Info.plist")
[[ $version == "$(plutil -extract CFBundleShortVersionString raw Info.plist)" ]] || { echo 'Rebuild the app first.' >&2; exit 1; }
stage=$(mktemp -d "$PWD/build/package.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
copy="$stage/Kwanwoo Chat.app"
ditto "$app" "$copy"
if [[ $mode != local ]]; then
    rights="$stage/rights.plist"
    plutil -create xml1 "$rights"
    add_right() { /usr/libexec/PlistBuddy -c "Add :$1 $2 $3" "$rights"; }
    add_right com.apple.security.device.camera bool true
    add_right com.apple.security.device.audio-input bool true
    if [[ -n ${MAC_PUSH_PROFILE:-} ]]; then
        profile="$stage/profile.plist"
        security cms -D -i "$MAC_PUSH_PROFILE" >"$profile"
        entitlement() { /usr/libexec/PlistBuddy -c "Print :Entitlements:$1" "$profile"; }
        team=$(entitlement com.apple.developer.team-identifier)
        identifier=$(entitlement com.apple.application-identifier)
        environment=$(entitlement com.apple.developer.aps-environment)
        [[ $identifier == "$team.com.kwanwoo.app.macchat" && $environment == production ]] || {
            echo 'A matching Developer ID production APNs profile is required.' >&2; exit 1; }
        add_right com.apple.developer.team-identifier string "$team"
        add_right com.apple.application-identifier string "$identifier"
        add_right com.apple.developer.aps-environment string "$environment"
        install -m 644 "$MAC_PUSH_PROFILE" "$copy/Contents/embedded.provisionprofile"
        plutil -insert DesktopPush -bool true "$copy/Contents/Info.plist"
    fi
    sign=(codesign --force --options runtime --timestamp --sign "$DEVELOPER_ID_APPLICATION")
    "${sign[@]}" "$copy/Contents/Frameworks/WebRTC.framework"
    "${sign[@]}" --entitlements "$rights" "$copy"
    codesign --verify --strict --deep "$copy"
    codesign --display -vv "$copy" 2>&1 | grep -q '^Authority=Developer ID Application:' || {
        echo 'A valid Developer ID Application signature is required.' >&2; exit 1; }
fi
if [[ $mode == notarize ]]; then
    ditto -c -k --keepParent "$copy" "$stage/submit.zip"
    xcrun notarytool submit "$stage/submit.zip" --keychain-profile "$NOTARY_PROFILE" --wait
    xcrun stapler staple "$copy"
    xcrun stapler validate "$copy"
    spctl --assess --type execute "$copy"
fi
archive="build/Kwanwoo-Chat-$version-$(uname -m)-$mode.zip"
ditto -c -k --keepParent "$copy" "$stage/app.zip"
unzip -tq "$stage/app.zip"
mv "$stage/app.zip" "$archive"
shasum -a 256 "$archive" > "$archive.sha256"
echo "$archive"
