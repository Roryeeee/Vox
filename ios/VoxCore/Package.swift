// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "VoxCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [.library(name: "VoxCore", targets: ["VoxCore"])],
    targets: [
        .target(name: "VoxCore"),
        .testTarget(name: "VoxCoreTests", dependencies: ["VoxCore"]),
    ]
)
