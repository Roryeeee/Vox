import SwiftUI
import UIKit

// MARK: shapes

/// A rectangle with each corner cut off at 45 degrees.
struct CutShape: Shape {
    var tl: CGFloat = 0
    var tr: CGFloat = 0
    var br: CGFloat = 0
    var bl: CGFloat = 0

    static func all(_ n: CGFloat) -> CutShape { CutShape(tl: n, tr: n, br: n, bl: n) }

    func path(in r: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: r.minX + tl, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX - tr, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX, y: r.minY + tr))
        p.addLine(to: CGPoint(x: r.maxX, y: r.maxY - br))
        p.addLine(to: CGPoint(x: r.maxX - br, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX + bl, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX, y: r.maxY - bl))
        p.addLine(to: CGPoint(x: r.minX, y: r.minY + tl))
        p.closeSubpath()
        return p
    }
}

private struct TickShape: Shape {
    func path(in r: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: r.minX + r.width * 0.05, y: r.minY + r.height * 0.52))
        p.addLine(to: CGPoint(x: r.minX + r.width * 0.38, y: r.minY + r.height * 0.85))
        p.addLine(to: CGPoint(x: r.minX + r.width * 0.95, y: r.minY + r.height * 0.15))
        return p
    }
}

// MARK: text

/// Phosphor text: terminal font with a soft glow.
struct PText: View {
    let text: String
    var size: CGFloat = 20
    var color: Color = Phos.bone
    var font: Font? = nil
    var glow = true
    var tracking: CGFloat = 0
    var align: TextAlignment = .leading
    var lines: Int? = nil

    init(_ text: String, size: CGFloat = 20, color: Color = Phos.bone, font: Font? = nil, glow: Bool = true,
         tracking: CGFloat = 0, align: TextAlignment = .leading, lines: Int? = nil) {
        self.text = text
        self.size = size
        self.color = color
        self.font = font
        self.glow = glow
        self.tracking = tracking
        self.align = align
        self.lines = lines
    }

    var body: some View {
        Text(text)
            .font(font ?? CogFont.mono(size))
            .tracking(tracking)
            .foregroundColor(color)
            .shadow(color: glow ? color.opacity(0.7) : .clear, radius: 4)
            .multilineTextAlignment(align)
            .lineLimit(lines)
    }
}

/// Small spaced-out caps label in the angular label font.
struct Label2: View {
    let text: String
    var color: Color = Phos.soft
    var size: CGFloat = 12

    init(_ text: String, color: Color = Phos.soft, size: CGFloat = 12) {
        self.text = text
        self.color = color
        self.size = size
    }

    var body: some View {
        PText(text.uppercased(), size: size, color: color, font: CogFont.label(size), glow: false, tracking: 2.5)
    }
}

/// Blackletter title with a green glow.
struct GothicTitle: View {
    let text: String
    var size: CGFloat = 30
    var color: Color = Phos.greenLight

    init(_ text: String, size: CGFloat = 30, color: Color = Phos.greenLight) {
        self.text = text
        self.size = size
        self.color = color
    }

    var body: some View {
        PText(text, size: size, color: color, font: CogFont.gothic(size), align: .center)
    }
}

// MARK: panels

/// Riveted gunmetal frame with notched corners and a phosphor glow inside.
struct Panel<Content: View>: View {
    var notch: CGFloat = 10
    @ViewBuilder var content: () -> Content

    var body: some View {
        content()
            .background(
                ZStack {
                    CutShape.all(notch).fill(LinearGradient(
                        colors: [Color(hex: 0x6A6E63), Color(hex: 0x23261F), Color(hex: 0x4F5348)],
                        startPoint: .topLeading, endPoint: .bottomTrailing))
                    CutShape.all(notch - 1).fill(LinearGradient(colors: [Phos.iron2, Phos.iron], startPoint: .top, endPoint: .bottom)).padding(2)
                    CutShape.all(notch - 1).stroke(Phos.green.opacity(0.22), lineWidth: 1).padding(2)
                }
            )
    }
}

/// Divider: a green line with a glowing diamond in the middle.
struct Rule: View {
    var body: some View {
        ZStack {
            LinearGradient(colors: [.clear, Phos.greenMid, .clear], startPoint: .leading, endPoint: .trailing).frame(height: 1)
            Rectangle().fill(Phos.green).frame(width: 7, height: 7).rotationEffect(.degrees(45)).shadow(color: Phos.green, radius: 5)
        }
        .frame(height: 14)
        .padding(.horizontal, 16)
    }
}

// MARK: buttons

enum BtnStyle { case primary, dark, danger }

private struct VoxPressStyle: ButtonStyle {
    let style: BtnStyle
    let small: Bool
    let enabled: Bool

    func makeBody(configuration: Configuration) -> some View {
        let fg: Color = {
            switch style {
            case .primary: return Color(hex: 0x02140A)
            case .dark: return Phos.green
            case .danger: return Color(hex: 0xFFE9E4)
            }
        }()
        let fill: LinearGradient = {
            switch style {
            case .primary: return LinearGradient(colors: [Color(hex: 0x8BFFAC), Color(hex: 0x3FD06E), Color(hex: 0x1F8A45)], startPoint: .top, endPoint: .bottom)
            case .dark: return LinearGradient(colors: [Color(hex: 0x14221A), Color(hex: 0x08110B)], startPoint: .top, endPoint: .bottom)
            case .danger: return LinearGradient(colors: [Color(hex: 0xD6372D), Color(hex: 0x7A1010)], startPoint: .top, endPoint: .bottom)
            }
        }()
        return configuration.label
            .font(CogFont.label(small ? 12 : 14))
            .tracking(2)
            .foregroundColor(enabled ? fg : fg.opacity(0.4))
            .padding(.horizontal, small ? 10 : 16)
            .padding(.vertical, small ? 6 : 10)
            .background(CutShape.all(7).fill(fill))
            .overlay {
                if style == .dark { CutShape.all(7).stroke(Phos.greenDim, lineWidth: 1) }
            }
            .brightness(configuration.isPressed ? -0.3 : 0)
    }
}

struct VoxButton: View {
    let title: String
    var style: BtnStyle = .primary
    var small = false
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Text(title.uppercased()).lineLimit(1)
        }
        .buttonStyle(VoxPressStyle(style: style, small: small, enabled: enabled))
        .disabled(!enabled)
    }
}

/// The push-to-talk button's look; the caller attaches the press gesture.
struct HoldPill: View {
    let text: String
    let pressed: Bool

    var body: some View {
        Text(text.uppercased())
            .font(CogFont.label(12))
            .tracking(1.5)
            .lineLimit(1)
            .foregroundColor(pressed ? Color(hex: 0xFFE9E4) : Color(hex: 0x02140A))
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(CutShape.all(7).fill(pressed
                ? LinearGradient(colors: [Color(hex: 0xD6372D), Color(hex: 0x7A1010)], startPoint: .top, endPoint: .bottom)
                : LinearGradient(colors: [Color(hex: 0x8BFFAC), Color(hex: 0x3FD06E), Color(hex: 0x1F8A45)], startPoint: .top, endPoint: .bottom)))
    }
}

// MARK: inputs

struct TerminalField: View {
    @Binding var text: String
    var placeholder = ""
    var secret = false
    var multiline = false
    var size: CGFloat = 20

    var body: some View {
        Group {
            if secret {
                SecureField("", text: $text, prompt: Text(placeholder).foregroundColor(Phos.greenDim))
            } else if multiline {
                TextField("", text: $text, prompt: Text(placeholder).foregroundColor(Phos.greenDim), axis: .vertical).lineLimit(1...4)
            } else {
                TextField("", text: $text, prompt: Text(placeholder).foregroundColor(Phos.greenDim))
            }
        }
        .font(CogFont.mono(size))
        .foregroundColor(Phos.green)
        .tint(Phos.green)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .padding(.horizontal, 10)
        .padding(.vertical, 7)
        .background(Color(hex: 0x010402))
        .overlay(Rectangle().stroke(Phos.greenDim, lineWidth: 1))
    }
}

/// Toggle shaped like a cogitator lever.
struct LeverSwitch: View {
    @Binding var isOn: Bool

    var body: some View {
        ZStack(alignment: isOn ? .trailing : .leading) {
            Capsule().fill(Color(hex: 0x010402))
            Capsule().stroke(isOn ? Phos.green : Phos.greenDim, lineWidth: 2)
            Circle()
                .fill(isOn
                    ? RadialGradient(colors: [Color(hex: 0xEAFFF0), Color(hex: 0x2FB85D)], center: .center, startRadius: 0, endRadius: 10)
                    : RadialGradient(colors: [Color(hex: 0x8A8E82), Color(hex: 0x2A2D27)], center: .center, startRadius: 0, endRadius: 10))
                .frame(width: 18, height: 18)
                .padding(.horizontal, 3)
        }
        .frame(width: 58, height: 26)
        .shadow(color: isOn ? Phos.green.opacity(0.5) : .clear, radius: 6)
        .contentShape(Capsule())
        .onTapGesture { withAnimation(.easeInOut(duration: 0.25)) { isOn.toggle() } }
    }
}

/// Square tick box in the terminal style.
struct TickBox: View {
    let checked: Bool

    var body: some View {
        Rectangle().stroke(Phos.green, lineWidth: 1.5)
            .frame(width: 20, height: 20)
            .overlay {
                if checked { Rectangle().fill(Phos.green).padding(3) }
            }
    }
}

// MARK: message blocks

/// Incoming message: outlined terminal block with a `>` prompt and a bright left edge.
struct IncomingBlock<Content: View>: View {
    @ViewBuilder var content: () -> Content

    var body: some View {
        HStack(alignment: .top, spacing: 6) {
            PText(">", size: 20, color: Phos.green)
            VStack(alignment: .leading, spacing: 4) { content() }
        }
        .padding(.leading, 12)
        .padding(.trailing, 12)
        .padding(.vertical, 8)
        .background(LinearGradient(colors: [Phos.green.opacity(0.10), Phos.green.opacity(0.04)], startPoint: .top, endPoint: .bottom))
        .clipShape(CutShape(tl: 0, tr: 9, br: 0, bl: 9))
        .overlay(CutShape(tl: 0, tr: 9, br: 0, bl: 9).stroke(Phos.greenDim, lineWidth: 1))
        .overlay(alignment: .leading) { Rectangle().fill(Phos.green).frame(width: 3) }
    }
}

/// Outgoing message: inverted phosphor block (black text on bright green).
struct OutgoingBlock<Content: View>: View {
    @ViewBuilder var content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 4) { content() }
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .background(LinearGradient(colors: [Color(hex: 0x8BFFAC), Color(hex: 0x4FE07C), Color(hex: 0x2FB85D)], startPoint: .top, endPoint: .bottom))
            .clipShape(CutShape(tl: 9, tr: 0, br: 9, bl: 0))
    }
}

/// Ring with a tick: the "received" mark that replaces a wax seal.
struct CheckRing: View {
    var body: some View {
        ZStack {
            Circle().stroke(Phos.green, lineWidth: 1.5)
            TickShape().stroke(Phos.green, style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round)).padding(3)
        }
        .frame(width: 13, height: 13)
    }
}

// MARK: CRT overlay

private enum Scan {
    static let tile: UIImage = {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 3, height: 3))
        return renderer.image { ctx in
            UIColor.black.withAlphaComponent(0.26).setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 3, height: 1))
        }
    }()
}

/// CRT look drawn over the whole app: scanlines, vignette, a slow flicker and a faint band rolling down the screen.
/// It does not take touches.
struct CrtOverlay: View {
    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            TimelineView(.animation) { tl in
                let t = tl.date.timeIntervalSinceReferenceDate
                let roll = CGFloat(t.truncatingRemainder(dividingBy: 7.5) / 7.5)
                let phase = t.truncatingRemainder(dividingBy: 6)
                let flick: Double = (phase > 5.5 && phase < 5.7) ? 0.78 : ((phase > 5.8 && phase < 5.95) ? 0.88 : 1)
                ZStack {
                    Image(uiImage: Scan.tile).resizable(resizingMode: .tile)
                    RadialGradient(colors: [.clear, Color.black.opacity(0.55)], center: .center,
                                   startRadius: min(w, h) * 0.35, endRadius: max(w, h) * 0.75)
                    LinearGradient(colors: [.clear, Phos.green.opacity(0.10), .clear], startPoint: .top, endPoint: .bottom)
                        .frame(height: 46)
                        .offset(y: -h / 2 - 46 + (h + 92) * roll)
                }
                .frame(width: w, height: h)
                .opacity(flick)
            }
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
    }
}

/// Dim a photo and tint it green, like a pict-capture on a cogitator.
extension View {
    func pictTint() -> some View {
        self.grayscale(1).colorMultiply(Color(hex: 0x6BFFA0)).contrast(1.1)
    }
}
