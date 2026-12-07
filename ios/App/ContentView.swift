import SwiftUI
import VoxCore

func convoTitle(_ convo: String, _ state: UIState) -> String {
    if convo == Messenger.mesh { return "Open Vox-Net" }
    if convo.hasPrefix("dm:") {
        let id = String(convo.dropFirst(3))
        return state.peers.first { $0.id == id }?.nick ?? String(id.prefix(6))
    }
    if convo.hasPrefix("grp:") {
        let id = String(convo.dropFirst(4))
        return state.groups.first { $0.id == id }?.name ?? "Squad"
    }
    return convo
}

func clockText(_ ts: Int64) -> String {
    let f = DateFormatter()
    f.dateFormat = "HH:mm"
    return f.string(from: Date(timeIntervalSince1970: Double(ts) / 1000))
}

// MARK: root

struct RootView: View {
    @EnvironmentObject var model: AppModel
    @State private var showSplash = true

    var body: some View {
        ZStack {
            Phos.void.ignoresSafeArea()
            if showSplash {
                SplashView { withAnimation(.easeIn(duration: 0.4)) { showSplash = false } }
                    .transition(.opacity)
            } else {
                HomeRoot()
            }
            CrtOverlay()
        }
        .preferredColorScheme(.dark)
        .fullScreenCover(isPresented: Binding(get: { model.state.call != nil }, set: { _ in })) {
            CallView()
        }
    }
}

struct HomeRoot: View {
    @State private var path: [String] = []
    @State private var newGroup = false

    var body: some View {
        NavigationStack(path: $path) {
            HomeScreen(openChat: { path.append($0) }, newGroup: { newGroup = true })
                .toolbar(.hidden, for: .navigationBar)
                .navigationDestination(for: String.self) { ChatView(convo: $0) }
        }
        .fullScreenCover(isPresented: $newGroup) { NewGroupView() }
    }
}

// MARK: home

private enum HomeTab: CaseIterable {
    case channels, auspex, rites

    var label: String {
        switch self {
        case .channels: return "Channels"
        case .auspex: return "Auspex"
        case .rites: return "Rites"
        }
    }
    var title: String {
        switch self {
        case .channels: return "Vox Channels"
        case .auspex: return "Auspex"
        case .rites: return "Cogitator Rites"
        }
    }
    var subtitle: String {
        switch self {
        case .channels: return "++ BY THE GRACE OF THE OMNISSIAH ++"
        case .auspex: return "PROXIMITY AUGUR-ARRAY"
        case .rites: return "TECH-PRIEST CONFIGURATION"
        }
    }
    var icon: String {
        switch self {
        case .channels: return "text.bubble"
        case .auspex: return "dot.radiowaves.left.and.right"
        case .rites: return "gearshape"
        }
    }
}

struct HomeScreen: View {
    let openChat: (String) -> Void
    let newGroup: () -> Void
    @State private var tab: HomeTab = .channels

    var body: some View {
        VStack(spacing: 0) {
            VStack(spacing: 2) {
                if tab == .channels { EmblemView().frame(width: 34, height: 34) }
                GothicTitle(tab.title, size: 30)
                Label2(tab.subtitle, color: Phos.muted, size: 11)
            }
            .padding(.top, 8)
            Rule().padding(.vertical, 4)

            Group {
                switch tab {
                case .channels: ChatsTab(openChat: openChat, newGroup: newGroup)
                case .auspex: AuspexTab(openChat: openChat)
                case .rites: RitesTab()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

            tabBar
        }
    }

    private var tabBar: some View {
        VStack(spacing: 0) {
            Rectangle().fill(Phos.metalLight).frame(height: 2)
            HStack(spacing: 0) {
                ForEach(HomeTab.allCases, id: \.self) { t in
                    let tint = t == tab ? Phos.green : Color(hex: 0x3D8F5C)
                    Button { tab = t } label: {
                        VStack(spacing: 3) {
                            Image(systemName: t.icon).font(.system(size: 20)).foregroundColor(tint)
                                .shadow(color: t == tab ? Phos.green : .clear, radius: 4)
                            Label2(t.label, color: tint, size: 11)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.top, 8)
                        .padding(.bottom, 6)
                    }
                    .buttonStyle(.plain)
                }
            }
            .background(LinearGradient(colors: [Color(hex: 0x0B140E), Color(hex: 0x030604)], startPoint: .top, endPoint: .bottom))
        }
    }
}

// MARK: channels

private struct ChatsTab: View {
    let openChat: (String) -> Void
    let newGroup: () -> Void
    @EnvironmentObject var model: AppModel

    private var convos: [String] {
        var keys = Set(model.state.messages.keys)
        for g in model.state.groups { keys.insert("grp:" + g.id) }
        keys.remove(Messenger.mesh)
        return keys.sorted { (model.state.messages[$0]?.last?.ts ?? 0) > (model.state.messages[$1]?.last?.ts ?? 0) }
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                HStack {
                    Spacer()
                    VoxButton(title: "+ Muster a squad", style: .dark, small: true, action: newGroup)
                }
                row(Messenger.mesh, title: "Open Vox-Net", preview: "All souls within vox-range", sigil: "✠", live: true, unread: unread(Messenger.mesh))
                ForEach(convos, id: \.self) { convo in
                    let title = convoTitle(convo, model.state)
                    row(convo, title: title, preview: preview(for: convo), sigil: convo.hasPrefix("grp:") ? "☩" : String(title.prefix(1)).uppercased(), live: false, unread: unread(convo))
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 4)
        }
    }

    private func unread(_ convo: String) -> Int {
        let mark = model.readMarks[convo] ?? 0
        return (model.state.messages[convo] ?? []).filter { !$0.outgoing && $0.kind != MsgKind.system && $0.ts > mark }.count
    }

    private func preview(for convo: String) -> String {
        guard let last = model.state.messages[convo]?.last else { return "No transmissions yet" }
        if last.kind == MsgKind.image { return "[ PICT ]" }
        if last.kind == MsgKind.voice { return "[ VOX-CLIP ]" }
        return last.text
    }

    private func row(_ convo: String, title: String, preview: String, sigil: String, live: Bool, unread: Int) -> some View {
        Button { openChat(convo) } label: {
            Panel {
                HStack(spacing: 12) {
                    PText(sigil, size: 20, color: Phos.green)
                        .frame(width: 38, height: 38)
                        .background(Color(hex: 0x020A05))
                        .clipShape(CutShape.all(10))
                        .overlay(CutShape.all(10).stroke(Phos.green, lineWidth: 1.5))
                    VStack(alignment: .leading, spacing: 0) {
                        PText(title.uppercased(), size: 20, tracking: 1.5, lines: 1)
                        HStack(spacing: 6) {
                            if live { Circle().fill(Phos.green).frame(width: 7, height: 7) }
                            PText(preview, size: 18, color: Phos.muted, glow: false, lines: 1)
                        }
                    }
                    Spacer(minLength: 0)
                    if unread > 0 {
                        PText(unread > 99 ? "99+" : String(unread), size: 18, color: Color(hex: 0xFFD9D4), glow: false)
                            .padding(.horizontal, 7)
                            .background(Phos.blood)
                            .overlay(Rectangle().stroke(Phos.bloodLight, lineWidth: 1))
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 11)
            }
        }
        .buttonStyle(.plain)
    }
}

// MARK: auspex

private struct AuspexTab: View {
    let openChat: (String) -> Void
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var transport: BleTransport

    var body: some View {
        let online = model.state.peers.filter { $0.online }.count
        ScrollView {
            VStack(alignment: .leading, spacing: 4) {
                PText("++ SCANNING 2.4 GHZ BAND ++ \(online) CONTACTS", size: 17, color: Phos.green)
                PText("\(transport.status.uppercased()) · LINKS: \(model.state.linkCount)", size: 15, color: Phos.muted, glow: false)
                HStack { Spacer(); Radar(peers: model.state.peers); Spacer() }.padding(.vertical, 6)
                if model.state.peers.isEmpty {
                    PText("AUSPEX RETURNS NO CONTACTS", size: 19, color: Phos.greenDim)
                }
                ForEach(model.state.peers) { p in
                    Button { openChat("dm:" + p.id) } label: { contactRow(p) }.buttonStyle(.plain)
                    Rectangle().fill(Phos.greenDeep.opacity(0.6)).frame(height: 1)
                }
            }
            .padding(.horizontal, 14)
        }
    }

    private func bars(for p: PeerInfo) -> Int {
        if !p.online { return 0 }
        let age = Int64(Date().timeIntervalSince1970 * 1000) - p.lastSeen
        if age < 12_000 { return 4 }
        if age < 24_000 { return 3 }
        return 2
    }

    private func contactRow(_ p: PeerInfo) -> some View {
        let n = bars(for: p)
        return HStack(spacing: 10) {
            PText(p.nick.uppercased(), size: 20, color: p.online ? Phos.green : Phos.greenDim, lines: 1)
            Spacer()
            PText(p.online ? "ONLINE" : "NO RETURN", size: 16, color: p.online ? Phos.green : Phos.greenDim, glow: false)
            HStack(alignment: .bottom, spacing: 2) {
                ForEach(1...4, id: \.self) { i in
                    Rectangle().fill(i <= n ? Phos.green : Color(hex: 0x143A22)).frame(width: 4, height: CGFloat(i * 3 + 2))
                }
            }
        }
        .padding(.vertical, 9)
        .padding(.horizontal, 4)
        .contentShape(Rectangle())
    }
}

/// Radar picture. Positions are only for show: Bluetooth gives no direction.
private struct Radar: View {
    let peers: [PeerInfo]

    private func hash(_ s: String) -> Int {
        s.utf8.reduce(7) { ($0 &* 31 &+ Int($1)) & 0x7FFFFFFF }
    }

    var body: some View {
        TimelineView(.animation) { tl in
            let t = tl.date.timeIntervalSinceReferenceDate
            let sweep = t.truncatingRemainder(dividingBy: 3.6) / 3.6 * 360
            let pulse = 0.675 + 0.325 * sin(t * 3.5)
            Canvas { ctx, size in
                let c = CGPoint(x: size.width / 2, y: size.height / 2)
                let r = min(size.width, size.height) / 2 - 1
                let disc = Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r))
                ctx.fill(disc, with: .radialGradient(Gradient(colors: [Phos.green.opacity(0.06), Color.black.opacity(0.7)]), center: c, startRadius: 0, endRadius: r))
                for i in 1...3 {
                    let rr = r * CGFloat(i) / 3
                    ctx.stroke(Path(ellipseIn: CGRect(x: c.x - rr, y: c.y - rr, width: 2 * rr, height: 2 * rr)), with: .color(Phos.green.opacity(0.28)), lineWidth: 1)
                }
                var cross = Path()
                cross.move(to: CGPoint(x: c.x, y: 0))
                cross.addLine(to: CGPoint(x: c.x, y: size.height))
                cross.move(to: CGPoint(x: 0, y: c.y))
                cross.addLine(to: CGPoint(x: size.width, y: c.y))
                ctx.stroke(cross, with: .color(Phos.green.opacity(0.25)), lineWidth: 1)
                let stops: [Gradient.Stop] = [
                    .init(color: .clear, location: 0),
                    .init(color: .clear, location: 0.8),
                    .init(color: Phos.green.opacity(0.55), location: 1),
                ]
                ctx.fill(disc, with: .conicGradient(Gradient(stops: stops), center: c, angle: .degrees(sweep)))
                ctx.stroke(disc, with: .color(Phos.greenDim), lineWidth: 2)
                for p in peers {
                    let h = hash(p.id)
                    let a = Double(h % 360) * .pi / 180
                    let d: CGFloat = p.online ? 0.25 + CGFloat((h / 7) % 55) / 100 : 0.88
                    let pos = CGPoint(x: c.x + CGFloat(sin(a)) * d * r, y: c.y - CGFloat(cos(a)) * d * r)
                    if p.online {
                        ctx.fill(Path(ellipseIn: CGRect(x: pos.x - 9, y: pos.y - 9, width: 18, height: 18)), with: .color(Phos.green.opacity(0.25 * pulse)))
                        ctx.fill(Path(ellipseIn: CGRect(x: pos.x - 4.5, y: pos.y - 4.5, width: 9, height: 9)), with: .color(Phos.green.opacity(pulse)))
                    } else {
                        ctx.fill(Path(ellipseIn: CGRect(x: pos.x - 3, y: pos.y - 3, width: 6, height: 6)), with: .color(Phos.greenDim))
                    }
                }
                ctx.fill(Path(ellipseIn: CGRect(x: c.x - 5, y: c.y - 5, width: 10, height: 10)), with: .color(Phos.amber))
            }
        }
        .frame(width: 240, height: 240)
    }
}

// MARK: rites

private struct SectionLabel: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Label2("[ \(text) ]", color: Phos.soft, size: 12) }
}

private struct RitesTab: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var net: InternetTransport
    @State private var nickname = ""
    @State private var netOn = false
    @State private var netUrl = ""
    @State private var netPass = ""
    @State private var confirmWipe = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 6) {
                    SectionLabel("DESIGNATION")
                    TerminalField(text: $nickname)
                    VoxButton(title: "Inscribe", small: true) { model.messenger.setNickname(nickname) }
                }
                VStack(alignment: .leading, spacing: 4) {
                    SectionLabel("VOX IDENT")
                    PText(spaced(model.myId), size: 20, color: Phos.green)
                }
                VStack(alignment: .leading, spacing: 4) {
                    SectionLabel("GENE-SEAL")
                    PText(model.myFingerprint, size: 20, color: Phos.green)
                    PText("Compare this seal in person before trusting a new voice.", size: 17, color: Phos.muted, glow: false)
                }
                relayPanel
                exterminatus
            }
            .padding(14)
        }
        .onAppear {
            nickname = model.state.nickname
            netOn = model.netEnabled
            netUrl = model.netUrl
            netPass = model.netPassphrase
        }
        .overlay { if confirmWipe { wipeDialog } }
    }

    private func spaced(_ s: String) -> String {
        var out = ""
        for (i, ch) in s.enumerated() {
            if i > 0 && i % 4 == 0 { out.append(" ") }
            out.append(ch)
        }
        return out
    }

    private var relayPanel: some View {
        Panel {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        SectionLabel("ASTROPATHIC RELAY")
                        PText("Use the warp-net when the vox-range fails", size: 17, color: Phos.muted, glow: false)
                    }
                    Spacer()
                    LeverSwitch(isOn: $netOn)
                }
                SectionLabel("CIPHER LITANY")
                TerminalField(text: $netPass, placeholder: "same on both vox-casters", secret: true)
                SectionLabel("RELAY SHRINE")
                TerminalField(text: $netUrl, size: 16)
                VoxButton(title: "Bind relay", small: true) { model.applyInternet(enabled: netOn, url: netUrl, passphrase: netPass) }
                PText("RELAY: \(net.status.uppercased())", size: 18, color: Phos.green)
                PText("Every transmission is sealed twice. The shrine sees only static and your location. Use a long litany and share it only with those you trust.",
                      size: 16, color: Phos.muted, glow: false)
            }
            .padding(14)
        }
    }

    private var exterminatus: some View {
        Button { confirmWipe = true } label: {
            PText("EXTERMINATUS", size: 16, color: Color(hex: 0xFFE9E4), font: CogFont.label(16), glow: false, tracking: 5)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 11)
                .background(LinearGradient(colors: [Color(hex: 0xC9261D), Color(hex: 0x5E0B0B)], startPoint: .top, endPoint: .bottom))
                .overlay(Rectangle().stroke(Color(hex: 0xFF6A5E), lineWidth: 1))
                .padding(.horizontal, 6)
                .padding(.vertical, 6)
                .background(stripes)
        }
        .buttonStyle(.plain)
    }

    private var stripes: some View {
        Canvas { ctx, size in
            let w: CGFloat = 14
            var x = -size.height
            var i = 0
            while x < size.width {
                var p = Path()
                p.move(to: CGPoint(x: x, y: size.height))
                p.addLine(to: CGPoint(x: x + w, y: size.height))
                p.addLine(to: CGPoint(x: x + w + size.height, y: 0))
                p.addLine(to: CGPoint(x: x + size.height, y: 0))
                p.closeSubpath()
                ctx.fill(p, with: .color(i % 2 == 0 ? Color(hex: 0x8A1212) : Color(hex: 0x12090A)))
                x += w
                i += 1
            }
        }
    }

    private var wipeDialog: some View {
        ZStack {
            Color.black.opacity(0.86).ignoresSafeArea()
            VStack(spacing: 12) {
                GothicTitle("Purge all records?", size: 26, color: Phos.bloodLight)
                PText("Your identity, scrolls, squads and picts will be burned. Not even the Emperor shall recall them.",
                      size: 19, color: Color(hex: 0xFFB0A8), glow: false, align: .center)
                HStack(spacing: 10) {
                    VoxButton(title: "Abort", style: .dark) { confirmWipe = false }
                    VoxButton(title: "Purge", style: .danger) {
                        model.messenger.wipeEverything()
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) { exit(0) }
                    }
                }
            }
            .padding(20)
            .background(Color(hex: 0x0C0505))
            .clipShape(CutShape.all(10))
            .overlay(CutShape.all(10).stroke(Phos.bloodLight, lineWidth: 1.5))
            .padding(24)
        }
    }
}

// MARK: squads

struct NewGroupView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var selected = Set<String>()

    var body: some View {
        ZStack {
            Phos.void.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    VoxButton(title: "‹ Back", style: .dark, small: true) { dismiss() }
                    GothicTitle("Muster a Squad", size: 26).frame(maxWidth: .infinity)
                    Color.clear.frame(width: 56, height: 1)
                }
                Rule()
                SectionLabel("SQUAD DESIGNATION")
                TerminalField(text: $name, placeholder: "e.g. Kasrkin-Seven")
                SectionLabel("ENLIST CONTACTS")
                ScrollView {
                    VStack(spacing: 0) {
                        ForEach(model.state.peers) { p in
                            Button {
                                if selected.contains(p.id) { selected.remove(p.id) } else { selected.insert(p.id) }
                            } label: {
                                HStack(spacing: 12) {
                                    TickBox(checked: selected.contains(p.id))
                                    PText(p.nick.uppercased() + (p.online ? "" : " (NO RETURN)"), size: 20, color: p.online ? Phos.green : Phos.greenDim)
                                    Spacer()
                                }
                                .padding(.vertical, 9)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                VoxButton(title: "Muster", enabled: !name.trimmingCharacters(in: .whitespaces).isEmpty && !selected.isEmpty) {
                    model.messenger.createGroup(name: name, memberIds: Array(selected))
                    dismiss()
                }
                .frame(maxWidth: .infinity)
            }
            .padding(14)
            CrtOverlay()
        }
    }
}

struct GroupInfoView: View {
    let gid: String
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let group = model.state.groups.first { $0.id == gid }
        ZStack {
            Phos.void.ignoresSafeArea()
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    VoxButton(title: "‹ Back", style: .dark, small: true) { dismiss() }
                    GothicTitle(group?.name ?? "Squad Roster", size: 26).frame(maxWidth: .infinity)
                    Color.clear.frame(width: 56, height: 1)
                }
                Rule()
                if let g = group {
                    SectionLabel("SQUAD ROSTER")
                    ForEach(g.members, id: \.self) { member in
                        HStack {
                            PText(memberName(member) + (member == g.owner ? "  [COMMANDER]" : ""), size: 20)
                            Spacer()
                            if g.owner == model.myId && member != model.myId {
                                VoxButton(title: "Excommunicate", style: .danger, small: true) {
                                    model.messenger.removeMember(gid: gid, memberId: member)
                                }
                            }
                        }
                    }
                    PText("Removing a soul gives the squad a new key. They may still read old scrolls, never new ones.", size: 17, color: Phos.muted, glow: false)
                } else {
                    PText("YOU ARE NO LONGER IN THIS SQUAD.", size: 20, color: Phos.greenDim)
                }
                Spacer()
            }
            .padding(14)
            CrtOverlay()
        }
    }

    private func memberName(_ id: String) -> String {
        if id == model.myId { return "YOU" }
        return (model.state.peers.first { $0.id == id }?.nick ?? String(id.prefix(6))).uppercased()
    }
}

// MARK: call

struct CallView: View {
    @EnvironmentObject var model: AppModel
    @State private var speaker = true

    var body: some View {
        let call = model.state.call
        let active = call?.state == CallState.active
        let ringingIn = call?.state == CallState.inRinging
        ZStack {
            Color(hex: 0x010503).ignoresSafeArea()
            TimelineView(.periodic(from: .now, by: 0.09)) { tl in
                Canvas { ctx, size in
                    var rng = SeededRandom(seed: UInt64(tl.date.timeIntervalSinceReferenceDate * 1000))
                    for _ in 0..<420 {
                        let a: Double = rng.next() < 0.08 ? 0.5 : 0.12
                        let rect = CGRect(x: rng.next() * size.width, y: rng.next() * size.height, width: 2, height: 2)
                        ctx.fill(Path(rect), with: .color(Phos.green.opacity(a)))
                    }
                }
            }
            .ignoresSafeArea()

            VStack {
                VStack(spacing: 8) {
                    EmblemView().frame(width: 64, height: 64)
                    GothicTitle(call?.peerName ?? "", size: 38)
                    TimelineView(.periodic(from: .now, by: 0.5)) { tl in
                        PText(statusText(call, now: tl.date), size: 20, color: Phos.green, tracking: 2)
                    }
                }
                Spacer()
                Scope(active: active)
                    .frame(height: 120)
                    .overlay(Rectangle().stroke(Phos.greenDim, lineWidth: 1))
                Spacer()
                VStack(spacing: 14) {
                    HStack(spacing: 12) {
                        if ringingIn { VoxButton(title: "Open link") { model.messenger.acceptCall() } }
                        VoxButton(title: ringingIn ? "Decline" : "Sever link", style: .danger) { model.messenger.endCall() }
                        if active {
                            VoxButton(title: speaker ? "Vox-Horn on" : "Vox-Horn", style: .dark) {
                                speaker.toggle()
                                model.audio.setSpeaker(speaker)
                            }
                        }
                    }
                    if active {
                        TimelineView(.periodic(from: .now, by: 1)) { _ in
                            PText("MIC \(model.audio.micStatus)  ·  SENT \(call?.framesSent ?? 0)  ·  HEARD \(call?.framesReceived ?? 0)",
                                  size: 16, color: model.audio.micStatus == "LIVE" ? Phos.green : Phos.amber, glow: false, align: .center)
                        }
                    }
                    PText("Use the volume buttons to adjust. Best within a few paces. Keep the screen lit.", size: 16, color: Phos.muted, glow: false, align: .center)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 34)
            CrtOverlay()
        }
    }

    private func statusText(_ call: CallInfo?, now: Date) -> String {
        guard let call else { return "" }
        switch call.state {
        case CallState.outRinging: return "OPENING VOX-LINK…"
        case CallState.inRinging: return "INCOMING VOX-LINK"
        default:
            let s = max(0, Int(now.timeIntervalSince1970 - Double(call.startedAt) / 1000))
            return String(format: "VOX-LINK ESTABLISHED · %02d:%02d", s / 60, s % 60)
        }
    }
}

/// Tiny deterministic random source for the static on the call screen.
private struct SeededRandom {
    private var state: UInt64
    init(seed: UInt64) { state = seed &+ 0x9E3779B97F4A7C15 }
    mutating func next() -> CGFloat {
        state = state &* 6364136223846793005 &+ 1442695040888963407
        return CGFloat((state >> 33) & 0x7FFFFFFF) / CGFloat(0x7FFFFFFF)
    }
}

private struct Scope: View {
    let active: Bool

    var body: some View {
        TimelineView(.animation) { tl in
            let t = tl.date.timeIntervalSinceReferenceDate
            Canvas { ctx, size in
                let grid = Phos.green.opacity(0.12)
                var gx: CGFloat = 0
                while gx < size.width {
                    var line = Path()
                    line.move(to: CGPoint(x: gx, y: 0))
                    line.addLine(to: CGPoint(x: gx, y: size.height))
                    ctx.stroke(line, with: .color(grid), lineWidth: 1)
                    gx += 34
                }
                var gy: CGFloat = 0
                while gy < size.height {
                    var line = Path()
                    line.move(to: CGPoint(x: 0, y: gy))
                    line.addLine(to: CGPoint(x: size.width, y: gy))
                    ctx.stroke(line, with: .color(grid), lineWidth: 1)
                    gy += 30
                }
                let amp: Double = active ? 18 + 14 * abs(sin(t * 0.7)) : 4
                var wave = Path()
                var rng = SeededRandom(seed: UInt64(t * 20))
                var x: CGFloat = 0
                while x <= size.width {
                    let xd = Double(x)
                    let a = sin(xd * 0.045 + t * 3) * amp * sin(xd * 0.012 + t)
                    let b = sin(xd * 0.13 + t * 5) * amp * 0.35
                    let noise = Double(rng.next() - 0.5) * (active ? 6 : 12)
                    let y = size.height / 2 + CGFloat(a + b + noise)
                    if x == 0 { wave.move(to: CGPoint(x: x, y: y)) } else { wave.addLine(to: CGPoint(x: x, y: y)) }
                    x += 3
                }
                ctx.stroke(wave, with: .color(Phos.green.opacity(0.25)), lineWidth: 6)
                ctx.stroke(wave, with: .color(Phos.green), lineWidth: 2)
            }
        }
        .background(Color(hex: 0x010401))
    }
}
