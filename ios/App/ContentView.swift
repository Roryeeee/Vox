import SwiftUI

struct ContentView: View {
    @StateObject private var mesh = BleMesh()

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Vox").font(.largeTitle).bold()
            Text("You are \"\(mesh.nickname)\"")

            Button {
                if mesh.running { mesh.stop() } else { mesh.start() }
            } label: {
                Text(mesh.running ? "Stop" : "Start mesh")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)

            Text("Nearby (\(mesh.peers.count))").font(.headline)
            List(mesh.peers.values.sorted { $0.lastSeen > $1.lastSeen }) { peer in
                HStack {
                    VStack(alignment: .leading) {
                        Text(peer.name ?? "(unknown)")
                        Text(String(peer.id.prefix(8))).font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    VStack(alignment: .trailing) {
                        Text(peer.connected ? "connected" : "seen")
                        if let rssi = peer.rssi {
                            Text("\(rssi) dBm").font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            .listStyle(.plain)

            Text("Log").font(.headline)
            List(Array(mesh.log.enumerated()), id: \.offset) { entry in
                Text(entry.element).font(.caption)
            }
            .listStyle(.plain)
        }
        .padding()
    }
}
