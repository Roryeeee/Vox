import SwiftUI
import VoxCore

struct ContentView: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Vox").font(.largeTitle).bold()
            Text("iOS pipeline works: built in GitHub Actions, sideloaded.")
            Text("Service UUID").font(.headline)
            Text(VoxUUIDs.service).font(.system(.footnote, design: .monospaced))
            Spacer()
        }
        .padding()
    }
}
