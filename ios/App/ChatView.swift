import PhotosUI
import SwiftUI
import UIKit
import VoxCore

struct ChatView: View {
    let convo: String
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var recording = false
    @State private var pickerItem: PhotosPickerItem?
    @State private var showInfo = false

    private var messages: [ChatMessage] { model.state.messages[convo] ?? [] }
    private var isMesh: Bool { convo == Messenger.mesh }
    private var isGroup: Bool { convo.hasPrefix("grp:") }
    private var isDM: Bool { convo.hasPrefix("dm:") }

    var body: some View {
        ZStack {
            Phos.void.ignoresSafeArea()
            VStack(spacing: 0) {
                header
                Rule()
                PText("+++ CHANNEL OPEN · SEALED +++", size: 16, color: Phos.greenDim, glow: false, align: .center)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 6)
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 12) {
                            ForEach(messages) { m in
                                BubbleView(msg: m, showName: isMesh || isGroup).id(m.id)
                            }
                            Color.clear.frame(height: 1).id("bottom")
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                    }
                    .onAppear {
                        scrollToBottom(proxy, animated: false)
                        model.markRead(convo)
                    }
                    .onChange(of: messages.count) { _ in
                        scrollToBottom(proxy)
                        model.markRead(convo)
                    }
                    .onChange(of: messages.last?.id) { _ in scrollToBottom(proxy) }
                }
                Rectangle().fill(Phos.metalLight).frame(height: 2)
                inputBar
            }
        }
        .toolbar(.hidden, for: .navigationBar)
        .fullScreenCover(isPresented: $showInfo) { GroupInfoView(gid: String(convo.dropFirst(4))) }
        .onChange(of: pickerItem) { item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self), let jpeg = ChatView.compress(data) {
                    model.messenger.sendFile(convo: convo, mime: Messenger.mimeImage, name: "photo.jpg", data: jpeg)
                }
                pickerItem = nil
            }
        }
    }

    private func scrollToBottom(_ proxy: ScrollViewProxy, animated: Bool = true) {
        DispatchQueue.main.async {
            if animated {
                withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo("bottom", anchor: .bottom) }
            } else {
                proxy.scrollTo("bottom", anchor: .bottom)
            }
        }
    }

    private var header: some View {
        HStack {
            VoxButton(title: "‹ Back", style: .dark, small: true) { dismiss() }
            GothicTitle(convoTitle(convo, model.state), size: 22).frame(maxWidth: .infinity)
            if isDM {
                VoxButton(title: "Vox-Link", small: true) { model.messenger.startCall(peerId: String(convo.dropFirst(3))) }
            } else if isGroup {
                VoxButton(title: "Roster", small: true) { showInfo = true }
            } else {
                Color.clear.frame(width: 64, height: 1)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 10)
    }

    private var inputBar: some View {
        HStack(spacing: 6) {
            if !isMesh {
                PhotosPicker(selection: $pickerItem, matching: .images) {
                    Text("PICT")
                        .font(CogFont.label(12))
                        .tracking(2)
                        .foregroundColor(Phos.green)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(CutShape.all(7).fill(Color(hex: 0x0B160F)))
                        .overlay(CutShape.all(7).stroke(Phos.greenDim, lineWidth: 1))
                }
            }
            TerminalField(text: $text, placeholder: "Enter text…", multiline: true)
            if text.trimmingCharacters(in: .whitespaces).isEmpty && !isMesh {
                HoldPill(text: recording ? "Release" : "Hold to Vox", pressed: recording)
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { _ in
                                if !recording {
                                    recording = true
                                    model.audio.startClip()
                                }
                            }
                            .onEnded { _ in
                                recording = false
                                if let clip = model.audio.finishClip() {
                                    model.messenger.sendFile(convo: convo, mime: Messenger.mimeVoice, name: "voice note", data: clip)
                                }
                            }
                    )
            } else {
                VoxButton(title: "Transmit", small: true) {
                    model.messenger.sendText(convo: convo, text: text)
                    text = ""
                }
            }
        }
        .padding(8)
        .background(Color(hex: 0x030705))
    }

    /// Shrinks a photo to about 360 px and at most ~45 KB of JPEG.
    static func compress(_ data: Data) -> Data? {
        guard let image = UIImage(data: data) else { return nil }
        let longest = max(image.size.width, image.size.height)
        let scale = min(1, 360 / longest)
        let size = CGSize(width: max(1, image.size.width * scale), height: max(1, image.size.height * scale))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let small = UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        var quality: CGFloat = 0.55
        while true {
            guard let jpeg = small.jpegData(compressionQuality: quality) else { return nil }
            if jpeg.count <= 45_000 || quality <= 0.2 { return jpeg }
            quality -= 0.1
        }
    }
}

struct BubbleView: View {
    let msg: ChatMessage
    let showName: Bool
    @EnvironmentObject var model: AppModel

    var body: some View {
        if msg.kind == MsgKind.system {
            PText("+++ \(msg.text.uppercased()) +++", size: 16, color: Phos.greenDim, glow: false, align: .center)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 4)
        } else {
            HStack {
                if msg.outgoing { Spacer(minLength: 40) }
                VStack(alignment: msg.outgoing ? .trailing : .leading, spacing: 3) {
                    if showName && !msg.outgoing {
                        Label2(msg.senderName, color: Phos.muted, size: 10).padding(.leading, 4)
                    }
                    if msg.outgoing {
                        OutgoingBlock { content(ink: Color(hex: 0x02140A)) }
                    } else {
                        IncomingBlock { content(ink: Phos.bone) }
                    }
                    statusLine
                }
                if !msg.outgoing { Spacer(minLength: 40) }
            }
        }
    }

    @ViewBuilder private func content(ink: Color) -> some View {
        switch msg.kind {
        case MsgKind.image:
            pictContent
        case MsgKind.voice:
            voiceContent(ink: ink)
        default:
            PText(msg.text, size: 21, color: ink, glow: !msg.outgoing)
        }
    }

    @ViewBuilder private var pictContent: some View {
        if let path = msg.filePath, let image = UIImage(contentsOfFile: path) {
            Image(uiImage: image).resizable().scaledToFit().frame(maxWidth: 240).pictTint()
            PText("PICT-CAPTURE", size: 15, color: msg.outgoing ? Color(hex: 0x02140A) : Phos.green)
        } else if msg.filePath != nil {
            PText("PICT CORRUPTED", size: 19, color: Phos.bloodLight)
        } else {
            PText("RECEIVING PICT… \(msg.progress)%", size: 19, color: Phos.green)
        }
    }

    @ViewBuilder private func voiceContent(ink: Color) -> some View {
        if let path = msg.filePath {
            HStack(spacing: 10) {
                Button { model.audio.playClip(path: path) } label: {
                    PText("▶", size: 14, color: Phos.green, glow: false)
                        .frame(width: 30, height: 30)
                        .background(Circle().fill(msg.outgoing ? Color(hex: 0x02140A) : Phos.greenDeep))
                }
                .buttonStyle(.plain)
                HStack(spacing: 2) {
                    ForEach(Array([6, 10, 16, 8, 20, 12, 22, 9, 14, 18, 7, 12, 20, 10, 6].enumerated()), id: \.offset) { entry in
                        Rectangle().fill(ink).frame(width: 3, height: CGFloat(entry.element))
                    }
                }
                PText(String(format: "%.1fs", model.audio.clipSeconds(path: path)), size: 17, color: ink, glow: false)
            }
        } else {
            PText("RECEIVING VOX-CLIP… \(msg.progress)%", size: 19, color: ink)
        }
    }

    private var statusLine: some View {
        HStack(spacing: 0) {
            PText(clockText(msg.ts) + "  ", size: 15, color: Phos.greenDim, glow: false)
            if msg.status == MsgStatus.failed {
                PText("SIGNAL LOST", size: 16, color: Phos.bloodLight)
            } else if msg.outgoing {
                switch msg.status {
                case MsgStatus.sending:
                    PText("TRANSMITTING…", size: 16, color: Phos.amber)
                case MsgStatus.sent:
                    PText("SENT +", size: 16, color: Phos.greenDim)
                default:
                    CheckRing()
                    PText(" RECEIVED ++", size: 16, color: Phos.green)
                }
            }
        }
        .padding(.horizontal, 4)
    }
}
