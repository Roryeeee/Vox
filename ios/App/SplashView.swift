import SwiftUI

private let bootLines = [
    "++ VOX-CASTER AWAKENING ++",
    "LITANY OF IGNITION ........ COMPLETE",
    "BINDING NOOSPHERIC CHANNELS . COMPLETE",
    "CALIBRATING AUGUR-ARRAY ..... COMPLETE",
    "COGITATOR LINK ........... STABLE",
    "AUSPEX ONLINE. THE EMPEROR PROTECTS.",
]

/// Opening sequence: the tube warms up as a bright line that opens into the picture, the eagle spins in with a green
/// glow, then the boot log types out. Tap anywhere to skip.
struct SplashView: View {
    let onDone: () -> Void

    @State private var started = Date()
    @State private var angle: Double = 0
    @State private var sway: Double = 0
    @State private var appear: Double = 0
    @State private var titleOpacity: Double = 0
    @State private var typed = [String]()
    @State private var finished = false

    var body: some View {
        ZStack {
            RadialGradient(colors: [Color(hex: 0x08170D), Color(hex: 0x010302)], center: .center, startRadius: 0, endRadius: 520)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                Spacer()
                ZStack {
                    TimelineView(.animation) { tl in
                        let pulse = 0.775 + 0.225 * sin(tl.date.timeIntervalSinceReferenceDate * 2.6)
                        Circle()
                            .fill(RadialGradient(colors: [Phos.green.opacity(0.28 * pulse * appear), .clear], center: .center, startRadius: 0, endRadius: 170))
                            .frame(width: 340, height: 340)
                    }
                    EmblemView()
                        .frame(width: 250, height: 250)
                        .scaleEffect(0.45 + 0.55 * min(1, angle / 300))
                        .rotation3DEffect(.degrees(angle + sway), axis: (x: 0, y: 1, z: 0), perspective: 0.5)
                        .opacity(appear)
                }
                .frame(height: 270)

                GothicTitle("Vox", size: 62).opacity(titleOpacity).padding(.top, 6)
                Label2("IMPERIAL VOX-CASTER", size: 11).opacity(titleOpacity)

                Spacer()
                VStack(alignment: .leading, spacing: 0) {
                    ForEach(Array(typed.suffix(6).enumerated()), id: \.offset) { entry in
                        PText(entry.element, size: 18, color: Phos.green, lines: 1)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 120, alignment: .topLeading)
                .padding(.horizontal, 24)

                Label2("TOUCH TO PROCEED", color: Phos.greenDim, size: 10).padding(.vertical, 12)
            }

            // tube warm-up: a bright line opens into the picture
            TimelineView(.animation) { tl in
                GeometryReader { geo in
                    let p = min(1, tl.date.timeIntervalSince(started) / 0.9)
                    if p < 1 {
                        let opening = p < 0.45
                        let w = geo.size.width * (opening ? max(0.02, p / 0.45) : 1)
                        let h = opening ? 2 : 2 + (geo.size.height - 2) * ((p - 0.45) / 0.55)
                        let a = opening ? 1 : 1 - (p - 0.45) / 0.55
                        Rectangle()
                            .fill(Color(hex: 0xD6FFE0).opacity(a))
                            .frame(width: w, height: h)
                            .position(x: geo.size.width / 2, y: geo.size.height / 2)
                    }
                }
            }
            .allowsHitTesting(false)
            .ignoresSafeArea()
        }
        .contentShape(Rectangle())
        .onTapGesture { finish() }
        .onAppear { startAnimations() }
        .task { await runBootLog() }
    }

    private func finish() {
        guard !finished else { return }
        finished = true
        onDone()
    }

    private func startAnimations() {
        started = Date()
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.7) {
            withAnimation(.easeOut(duration: 0.45)) { appear = 1 }
            withAnimation(.timingCurve(0.22, 0.8, 0.25, 1, duration: 3.4)) { angle = 900 }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.0) {
            withAnimation(.easeIn(duration: 1.2)) { titleOpacity = 1 }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 4.1) {
            withAnimation(.easeInOut(duration: 6).repeatForever(autoreverses: true)) { sway = 16 }
        }
    }

    private func runBootLog() async {
        try? await Task.sleep(nanoseconds: 1_500_000_000)
        for line in bootLines {
            typed.append("")
            let idx = typed.count - 1
            for i in 1...line.count {
                typed[idx] = String(line.prefix(i))
                try? await Task.sleep(nanoseconds: 18_000_000)
            }
            try? await Task.sleep(nanoseconds: 260_000_000)
        }
        try? await Task.sleep(nanoseconds: 900_000_000)
        finish()
    }
}
