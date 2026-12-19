// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "KwanwooChat",
    platforms: [.macOS(.v14)],
    targets: [
        // Same stasel/WebRTC M150 artifact as the iOS app.
        .binaryTarget(
            name: "WebRTC",
            url: "https://github.com/stasel/WebRTC/releases/download/150.0.0/WebRTC-M150.xcframework.zip",
            checksum: "f9890492b0016e4c88ab20f07867b8b420054caedc8a692b2ec6ac041f3cf6b2"
        ),
        .target(name: "ChatAudio", dependencies: ["WebRTC"], linkerSettings: [
            .linkedFramework("AudioUnit"), .linkedFramework("AudioToolbox"), .linkedFramework("CoreAudio")
        ]),
        .executableTarget(name: "KwanwooChat", dependencies: ["WebRTC", "ChatAudio"], linkerSettings: [
            .unsafeFlags(["-Xlinker", "-rpath", "-Xlinker", "@executable_path/../Frameworks"])
        ]),
        .testTarget(name: "KwanwooChatTests", dependencies: ["KwanwooChat", "WebRTC"])
    ]
)
