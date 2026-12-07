import SwiftUI

extension Color {
    init(hex: UInt32, opacity: Double = 1) {
        self.init(.sRGB,
                  red: Double((hex >> 16) & 0xFF) / 255,
                  green: Double((hex >> 8) & 0xFF) / 255,
                  blue: Double(hex & 0xFF) / 255,
                  opacity: opacity)
    }
}

/// Colours of the cogitator terminal: green phosphor on near-black, red and amber only for warnings.
enum Phos {
    static let void = Color(hex: 0x020604)
    static let iron = Color(hex: 0x06100A)
    static let iron2 = Color(hex: 0x0A1A10)
    static let green = Color(hex: 0x7DFF9A)
    static let greenLight = Color(hex: 0x9DFFB8)
    static let greenMid = Color(hex: 0x3FD06E)
    static let greenDim = Color(hex: 0x2F8A4C)
    static let greenDeep = Color(hex: 0x1C6234)
    static let bone = Color(hex: 0xC9FFD8)
    static let soft = Color(hex: 0x7FDC9A)
    static let muted = Color(hex: 0x4FA26A)
    static let blood = Color(hex: 0x8A1212)
    static let bloodLight = Color(hex: 0xFF4A3D)
    static let amber = Color(hex: 0xFF9D2E)
    static let metalLight = Color(hex: 0x4A4E45)
}

/// Fonts bundled in App/Fonts and registered through UIAppFonts (see project.yml).
enum CogFont {
    static func mono(_ size: CGFloat) -> Font { .custom("VT323-Regular", size: size) }
    static func label(_ size: CGFloat) -> Font { .custom("ShareTechMono-Regular", size: size) }
    static func gothic(_ size: CGFloat) -> Font { .custom("UnifrakturMaguntia", size: size) }
}
