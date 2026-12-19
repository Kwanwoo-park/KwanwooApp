#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

# Build in a clean staging area so a local build never inherits a profile.
mkdir -p build
stage=$(mktemp -d "$PWD/build/stage.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
swift build -c release -debug-info-format none "$@"
products=$(swift build -c release -debug-info-format none "$@" --show-bin-path)
app="$stage/Kwanwoo Chat.app"
icon="../iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources" "$app/Contents/Frameworks"
framework="$app/Contents/Frameworks/WebRTC.framework"
ditto "$products/WebRTC.framework" "$framework"
install -m 644 .build/artifacts/*/WebRTC/WebRTC.xcframework/LICENSE "$app/Contents/Resources/WebRTC-LICENSE.txt"
codesign --force --sign - "$framework"
install -m 755 "$products/KwanwooChat" "$app/Contents/MacOS/KwanwooChat"
install -m 644 Info.plist "$app/Contents/Info.plist"

# Generate the macOS icon set from the existing app artwork.
iconset="$stage/AppIcon.iconset"
mkdir -p "$iconset"
for size in 16 32 128 256 512; do
    sips -z "$size" "$size" "$icon" --out "$iconset/icon_${size}x${size}.png" >/dev/null
    sips -z "$((size * 2))" "$((size * 2))" "$icon" --out "$iconset/icon_${size}x${size}@2x.png" >/dev/null
done
# ICNS stores a big-endian size and a PNG payload for each scale.
swift - "$iconset" "$app/Contents/Resources/AppIcon.icns" <<'SWIFT'
import Foundation
func chunk(_ key: String, _ bytes: Data) -> Data {
    let length = withUnsafeBytes(of: UInt32(bytes.count + 8).bigEndian) { Data($0) }
    return Data(key.utf8) + length + bytes
}
let icons = URL(fileURLWithPath: CommandLine.arguments[1])
var payload = Data()
for (n, single, double) in [(16,"icp4","ic11"), (32,"icp5","ic12"), (128,"ic07","ic13"),
                             (256,"ic08","ic14"), (512,"ic09","ic10")] {
    for (type, suffix) in [(single,""), (double,"@2x")] {
        let url = icons.appendingPathComponent("icon_\(n)x\(n)\(suffix).png")
        payload += try chunk(type, Data(contentsOf: url))
    }
}
try chunk("icns", payload).write(to: URL(fileURLWithPath: CommandLine.arguments[2]))
SWIFT
codesign --force --sign - "$app"
codesign --verify --strict --deep "$app"
target="build/Kwanwoo Chat.app"
if [[ -e "$target" ]]; then mv "$target" "$stage/previous.app"; fi
if ! mv "$app" "$target"; then
    if [[ -e "$stage/previous.app" ]]; then mv "$stage/previous.app" "$target"; fi
    exit 1
fi
printf 'Built %s/%s\n' "$PWD" "$target"
