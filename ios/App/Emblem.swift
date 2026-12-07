import SwiftUI
import UIKit

/// ============================  YOUR LOGO GOES HERE  ============================
/// To use your own emblem instead of the drawn eagle, put a square PNG (transparent background,
/// ideally 512x512 or larger) at:
///
///     ios/App/emblem.png
///
/// The splash screen, headers and call screen will then show (and spin) your image.
/// Delete the file to go back to the drawn eagle. See docs/branding.md.
/// ================================================================================
private let customEmblem: UIImage? = {
    guard let path = Bundle.main.path(forResource: "emblem", ofType: "png") else { return nil }
    return UIImage(contentsOfFile: path)
}()

/// Tiny parser for the absolute SVG path commands the eagle uses: M L Q C Z.
enum SVGPath {
    static func parse(_ d: String) -> Path {
        var spaced = ""
        for ch in d {
            if ch.isLetter { spaced += " \(ch) " } else if ch == "," { spaced += " " } else { spaced.append(ch) }
        }
        let toks = spaced.split(separator: " ").map(String.init)
        var path = Path()
        var idx = 0
        var cmd = ""

        func num() -> CGFloat {
            defer { idx += 1 }
            return idx < toks.count ? CGFloat(Double(toks[idx]) ?? 0) : 0
        }
        func pt() -> CGPoint {
            let x = num()
            let y = num()
            return CGPoint(x: x, y: y)
        }

        while idx < toks.count {
            let t = toks[idx]
            if t.count == 1, let first = t.first, first.isLetter {
                cmd = t
                idx += 1
                if cmd == "Z" { path.closeSubpath() }
                continue
            }
            switch cmd {
            case "M":
                path.move(to: pt())
                cmd = "L"
            case "L":
                path.addLine(to: pt())
            case "Q":
                let c = pt()
                let e = pt()
                path.addQuadCurve(to: e, control: c)
            case "C":
                let c1 = pt()
                let c2 = pt()
                let e = pt()
                path.addCurve(to: e, control1: c1, control2: c2)
            default:
                idx += 1
            }
        }
        return path
    }
}

private struct EagleShape: Shape {
    let data: [String]
    var mirrored = false

    func path(in rect: CGRect) -> Path {
        var p = Path()
        for d in data { p.addPath(SVGPath.parse(d)) }
        var t = CGAffineTransform(scaleX: rect.width / 200, y: rect.height / 200)
        if mirrored { t = CGAffineTransform(translationX: 200, y: 0).scaledBy(x: -1, y: 1).concatenating(t) }
        return p.applying(t)
    }
}

private enum EagleParts {
    static let half = [EaglePaths.halfWing, EaglePaths.halfWing2, EaglePaths.halfWingtop, EaglePaths.halfNeck,
                       EaglePaths.halfHead, EaglePaths.halfBeak, EaglePaths.halfCrest, EaglePaths.halfLeg]
    static let ribs = [EaglePaths.halfRibs]
    static let center = [EaglePaths.tail, EaglePaths.body, EaglePaths.crown, EaglePaths.cog]
    static let skull = [EaglePaths.skull]
}

struct EmblemView: View {
    private let body_ = LinearGradient(
        stops: [.init(color: Color(hex: 0xD9FFE4), location: 0), .init(color: Color(hex: 0x6BEB92), location: 0.35),
                .init(color: Color(hex: 0x27A055), location: 0.7), .init(color: Color(hex: 0x0F5A2C), location: 1)],
        startPoint: .top, endPoint: .bottom)
    private let outline = Color(hex: 0x03170A)

    var body: some View {
        if let img = customEmblem {
            Image(uiImage: img).resizable().scaledToFit()
        } else {
            drawn
        }
    }

    private var drawn: some View {
        GeometryReader { geo in
            let k = geo.size.width / 200
            ZStack {
                Circle().stroke(Phos.greenDim, lineWidth: 1.2 * k).frame(width: 176 * k, height: 176 * k)
                eagle(fill: AnyShapeStyle(body_), stroke: true, k: k)
                EagleShape(data: EagleParts.ribs).stroke(outline, lineWidth: 0.9 * k)
                EagleShape(data: EagleParts.ribs, mirrored: true).stroke(outline, lineWidth: 0.9 * k)
                EagleShape(data: EagleParts.skull).fill(Color(hex: 0x010603))
                Group {
                    Circle().fill(Phos.green).frame(width: 5.2 * k, height: 5.2 * k).position(x: 95.5 * k, y: 88 * k)
                    Circle().fill(Phos.green).frame(width: 5.2 * k, height: 5.2 * k).position(x: 104.5 * k, y: 88 * k)
                    Circle().fill(Color(hex: 0x010603)).frame(width: 4 * k, height: 4 * k).position(x: 63 * k, y: 40 * k)
                    Circle().fill(Color(hex: 0x010603)).frame(width: 4 * k, height: 4 * k).position(x: 137 * k, y: 40 * k)
                }
                TimelineView(.animation) { tl in
                    let phase = tl.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3.4) / 3.4
                    let x0 = -0.7 + 2.2 * phase
                    eagle(fill: AnyShapeStyle(LinearGradient(
                        colors: [.clear, Color(hex: 0xC8FFD9, opacity: 0.38), .clear],
                        startPoint: UnitPoint(x: x0, y: 0), endPoint: UnitPoint(x: x0 + 0.4, y: 0.35))), stroke: false, k: k)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .aspectRatio(1, contentMode: .fit)
    }

    private func eagle(fill: AnyShapeStyle, stroke: Bool, k: CGFloat) -> some View {
        ZStack {
            EagleShape(data: EagleParts.half).fill(fill)
            EagleShape(data: EagleParts.half, mirrored: true).fill(fill)
            EagleShape(data: EagleParts.center).fill(fill)
            if stroke {
                EagleShape(data: EagleParts.half).stroke(outline, lineWidth: 0.8 * k)
                EagleShape(data: EagleParts.half, mirrored: true).stroke(outline, lineWidth: 0.8 * k)
                EagleShape(data: EagleParts.center).stroke(outline, lineWidth: 0.8 * k)
            }
        }
    }
}
