import PhotosUI
import SwiftUI
import UIKit
import VoxCore

struct ChatView: View {
    let convo: String
    @EnvironmentObject var model: AppModel
    @State private var text = ""
    @State private var recording = false
    @State private var pickerItem: PhotosPickerItem?
    @State private var showInfo = false

    private var messages: [ChatMessage] { model.state.messages[convo] ?? [] }
    private var isMesh: Bool { convo == Messenger.mesh }
    private var isGroup: Bool { convo.hasPrefix("grp:") }
    private var isDM: Bool { convo.hasPrefix("dm:") }

    var body: some View {
        VStack(spacing: 0) {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(spacing: 6) {
                        ForEach(messages) { m in
                            BubbleView(msg: m, showName: isMesh || isGroup).id(m.id)
                        }
                    }
                    .padding(8)
                }
                .onChange(of: messages.count) { _ in
                    if let last = messages.last { withAnimation { proxy.scrollTo(last.id, anchor: .bottom) } }
                }
            }
            Divider()
            inputBar
        }
        .navigationTitle(convoTitle(convo, model.state))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                if isDM {
                    Button("Call") { model.messenger.startCall(peerId: String(convo.dropFirst(3))) }
                } else if isGroup {
                    Button("Info") { showInfo = true }
                }
            }
        }
        .sheet(isPresented: $showInfo) { GroupInfoView(gid: String(convo.dropFirst(4))) }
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

    private var inputBar: some View {
        HStack(spacing: 8) {
            if !isMesh {
                PhotosPicker(selection: $pickerItem, matching: .images) { Text("Photo") }
            }
            TextField("Message", text: $text, axis: .vertical)
                .textFieldStyle(.roundedBorder)
                .lineLimit(1...4)
            if text.trimmingCharacters(in: .whitespaces).isEmpty && !isMesh {
                Text(recording ? "Release to send" : "Hold to talk")
                    .padding(.horizontal, 12).padding(.vertical, 8)
                    .background(recording ? Color.red : Color.accentColor)
                    .foregroundColor(.white)
                    .clipShape(Capsule())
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
                Button("Send") {
                    model.messenger.sendText(convo: convo, text: text)
                    text = ""
                }
            }
        }
        .padding(8)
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

    private static let timeFormat: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()

    var body: some View {
        if msg.kind == MsgKind.system {
            Text(msg.text).font(.caption).foregroundStyle(.secondary).frame(maxWidth: .infinity)
        } else {
            HStack {
                if msg.outgoing { Spacer(minLength: 40) }
                VStack(alignment: .leading, spacing: 4) {
                    if showName && !msg.outgoing { Text(msg.senderName).font(.caption2).foregroundStyle(.secondary) }
                    content
                    Text(timeText).font(.caption2).foregroundStyle(.secondary)
                }
                .padding(10)
                .background(msg.outgoing ? Color.accentColor.opacity(0.25) : Color.gray.opacity(0.2))
                .clipShape(RoundedRectangle(cornerRadius: 12))
                if !msg.outgoing { Spacer(minLength: 40) }
            }
        }
    }

    private var timeText: String {
        let time = BubbleView.timeFormat.string(from: Date(timeIntervalSince1970: Double(msg.ts) / 1000))
        if msg.status == MsgStatus.failed { return time + " failed" }
        if !msg.outgoing { return time }
        switch msg.status {
        case MsgStatus.sending: return time + " sending…"
        case MsgStatus.sent: return time + " sent"
        default: return time + " delivered"
        }
    }

    @ViewBuilder private var content: some View {
        switch msg.kind {
        case MsgKind.image:
            if let path = msg.filePath, let image = UIImage(contentsOfFile: path) {
                Image(uiImage: image).resizable().scaledToFit().frame(maxWidth: 260)
            } else {
                Text("Receiving photo… \(msg.progress)%")
            }
        case MsgKind.voice:
            if let path = msg.filePath {
                Button("Play voice note (\(String(format: "%.1f", model.audio.clipSeconds(path: path))) s)") { model.audio.playClip(path: path) }
            } else {
                Text("Receiving voice note… \(msg.progress)%")
            }
        default:
            Text(msg.text)
        }
    }
}
