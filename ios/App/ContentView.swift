import SwiftUI
import VoxCore

func convoTitle(_ convo: String, _ state: UIState) -> String {
    if convo == Messenger.mesh { return "Mesh (everyone nearby)" }
    if convo.hasPrefix("dm:") {
        let id = String(convo.dropFirst(3))
        return state.peers.first { $0.id == id }?.nick ?? String(id.prefix(6))
    }
    if convo.hasPrefix("grp:") {
        let id = String(convo.dropFirst(4))
        return state.groups.first { $0.id == id }?.name ?? "Group"
    }
    return convo
}

struct RootView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        TabView {
            ChatsTab()
                .tabItem { Label("Chats", systemImage: "message") }
            NearbyTab()
                .tabItem { Label("Nearby", systemImage: "antenna.radiowaves.left.and.right") }
            SettingsTab()
                .tabItem { Label("Settings", systemImage: "gear") }
        }
        .fullScreenCover(isPresented: Binding(get: { model.state.call != nil }, set: { _ in })) {
            CallView()
        }
    }
}

// MARK: chats

struct ChatsTab: View {
    @EnvironmentObject var model: AppModel
    @State private var newGroup = false

    private var convos: [String] {
        var keys = Set(model.state.messages.keys)
        for g in model.state.groups { keys.insert("grp:" + g.id) }
        keys.remove(Messenger.mesh)
        return keys.sorted { (model.state.messages[$0]?.last?.ts ?? 0) > (model.state.messages[$1]?.last?.ts ?? 0) }
    }

    var body: some View {
        NavigationStack {
            List {
                row(Messenger.mesh)
                ForEach(convos, id: \.self) { row($0) }
            }
            .navigationTitle("Vox")
            .navigationDestination(for: String.self) { ChatView(convo: $0) }
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) { Button("New group") { newGroup = true } }
            }
            .sheet(isPresented: $newGroup) { NewGroupView() }
        }
    }

    private func row(_ convo: String) -> some View {
        let last = model.state.messages[convo]?.last
        let preview: String
        if let last {
            preview = last.kind == MsgKind.image ? "Photo" : (last.kind == MsgKind.voice ? "Voice note" : last.text)
        } else {
            preview = "No messages yet"
        }
        return NavigationLink(value: convo) {
            VStack(alignment: .leading) {
                Text(convoTitle(convo, model.state)).font(.headline)
                Text(preview).font(.caption).lineLimit(1).foregroundStyle(.secondary)
            }
        }
    }
}

// MARK: nearby

struct NearbyTab: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var transport: BleTransport

    var body: some View {
        NavigationStack {
            List {
                Text("\(transport.status) · direct links: \(model.state.linkCount)").font(.caption)
                if model.state.peers.isEmpty {
                    Text("Nobody found yet. Keep Vox open on both phones, close together.")
                }
                ForEach(model.state.peers) { p in
                    NavigationLink(value: "dm:" + p.id) {
                        HStack {
                            VStack(alignment: .leading) {
                                Text(p.nick).font(.headline)
                                Text(p.id).font(.caption2).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text(p.online ? "online" : "offline").font(.caption)
                        }
                    }
                }
            }
            .navigationTitle("Nearby")
            .navigationDestination(for: String.self) { ChatView(convo: $0) }
        }
    }
}

// MARK: settings

struct SettingsTab: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var net: InternetTransport
    @State private var nickname = ""
    @State private var confirmWipe = false
    @State private var netOn = false
    @State private var netUrl = ""
    @State private var netPass = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("Nickname") {
                    TextField("Your nickname", text: $nickname)
                    Button("Save nickname") { model.messenger.setNickname(nickname) }
                }
                Section("Internet fallback") {
                    Toggle("Use the internet when available", isOn: $netOn)
                    SecureField("Room passphrase (same on both phones)", text: $netPass)
                    TextField("Server (MQTT over wss://)", text: $netUrl)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    Button("Apply") { model.applyInternet(enabled: netOn, url: netUrl, passphrase: netPass) }
                    Text("Status: \(net.status)").font(.footnote)
                    Text("Messages are end-to-end encrypted and wrapped again with a key from your passphrase. The server only sees scrambled data and your IP address. Use a long passphrase and share it only with people you trust.")
                        .font(.footnote)
                }
                Section("Your ID") { Text(model.myId).font(.system(.footnote, design: .monospaced)) }
                Section("Fingerprint (compare with a friend in person)") {
                    Text(model.myFingerprint).font(.system(.footnote, design: .monospaced))
                }
                Section {
                    Text("Messages are end-to-end encrypted. Keep the app open for the best results: iOS hides the Bluetooth service ID from other phones once Vox is in the background.")
                        .font(.footnote)
                }
                Section {
                    Button("Panic: erase everything", role: .destructive) { confirmWipe = true }
                }
            }
            .navigationTitle("Settings")
            .onAppear {
                nickname = model.state.nickname
                netOn = model.netEnabled
                netUrl = model.netUrl
                netPass = model.netPassphrase
            }
            .onChange(of: model.state.nickname) { nickname = $0 }
            .confirmationDialog("Erase identity, chats, groups and files, then close the app?", isPresented: $confirmWipe, titleVisibility: .visible) {
                Button("Erase everything", role: .destructive) {
                    model.messenger.wipeEverything()
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) { exit(0) }
                }
            }
        }
    }
}

// MARK: groups

struct NewGroupView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var selected = Set<String>()

    var body: some View {
        NavigationStack {
            Form {
                Section("Group name") { TextField("Name", text: $name) }
                Section("Add people (nearby or recently seen)") {
                    ForEach(model.state.peers) { p in
                        Button {
                            if selected.contains(p.id) { selected.remove(p.id) } else { selected.insert(p.id) }
                        } label: {
                            HStack {
                                Text(p.nick + (p.online ? "" : " (offline)"))
                                Spacer()
                                if selected.contains(p.id) { Image(systemName: "checkmark") }
                            }
                        }
                    }
                }
            }
            .navigationTitle("New group")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Create") {
                        model.messenger.createGroup(name: name, memberIds: Array(selected))
                        dismiss()
                    }
                    .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || selected.isEmpty)
                }
            }
        }
    }
}

struct GroupInfoView: View {
    let gid: String
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            if let g = model.state.groups.first(where: { $0.id == gid }) {
                List {
                    Section("Members") {
                        ForEach(g.members, id: \.self) { member in
                            HStack {
                                let name = member == model.myId ? "You" : (model.state.peers.first { $0.id == member }?.nick ?? String(member.prefix(6)))
                                Text(name + (member == g.owner ? " (owner)" : ""))
                                Spacer()
                                if g.owner == model.myId && member != model.myId {
                                    Button("Remove", role: .destructive) { model.messenger.removeMember(gid: gid, memberId: member) }
                                }
                            }
                        }
                    }
                    Section {
                        Text("Removing someone gives the group a new key. They can still read old messages but not new ones.").font(.footnote)
                    }
                }
                .navigationTitle(g.name)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } }
            } else {
                Text("You are no longer in this group.")
            }
        }
    }
}

// MARK: call

struct CallView: View {
    @EnvironmentObject var model: AppModel
    @State private var speaker = false
    @State private var now = Date()
    private let ticker = Timer.publish(every: 0.5, on: .main, in: .common).autoconnect()

    var body: some View {
        let call = model.state.call
        VStack(spacing: 20) {
            Spacer()
            Text(call?.peerName ?? "").font(.largeTitle)
            Text(status(call)).foregroundStyle(.secondary)
            HStack(spacing: 16) {
                if call?.state == CallState.inRinging {
                    Button("Answer") { model.messenger.acceptCall() }.buttonStyle(.borderedProminent)
                }
                Button(call?.state == CallState.inRinging ? "Decline" : "End", role: .destructive) { model.messenger.endCall() }
                    .buttonStyle(.borderedProminent)
                if call?.state == CallState.active {
                    Button(speaker ? "Speaker on" : "Speaker off") {
                        speaker.toggle()
                        model.audio.setSpeaker(speaker)
                    }
                    .buttonStyle(.bordered)
                }
            }
            Text("Calls work best within a few metres, or 1–2 phones apart. Keep the screen on.")
                .font(.footnote).multilineTextAlignment(.center).padding()
            Spacer()
        }
        .padding()
        .onReceive(ticker) { now = $0 }
    }

    private func status(_ call: CallInfo?) -> String {
        guard let call else { return "" }
        switch call.state {
        case CallState.outRinging: return "Calling…"
        case CallState.inRinging: return "Incoming call"
        default:
            let s = max(0, Int(now.timeIntervalSince1970 - Double(call.startedAt) / 1000))
            return String(format: "Connected  %d:%02d", s / 60, s % 60)
        }
    }
}
