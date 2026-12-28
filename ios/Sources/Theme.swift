import SwiftUI

extension Color {
    init(hex: UInt32) {
        self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }
    static let teal2 = Color(hex: 0x14D3C0)
    static let coral = Color(hex: 0xFF7A66)
    static let sand = Color(hex: 0xF5C97B)
    static let lagoon = Color(hex: 0x0E7490)
    static let deepSea = Color(hex: 0x04141C)

    /// RTL sends colours as "#RRGGBB".
    static func route(_ text: String?) -> Color {
        guard let text, let value = UInt32(text.trimmingCharacters(in: CharacterSet(charactersIn: "#")), radix: 16) else { return .teal2 }
        return Color(hex: value & 0xFFFFFF)
    }
}

/// Lagoon gradient with slow layered waves behind a title.
struct WaveHeader: View {
    let title: String
    let subtitle: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.largeTitle.bold())
            Text(subtitle).foregroundStyle(Color.sand)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 20).padding(.top, 8).padding(.bottom, 32)
        .background {
            TimelineView(.animation(minimumInterval: 1.0 / 30)) { context in
                let phase = context.date.timeIntervalSinceReferenceDate * 1.5
                Canvas { canvas, size in
                    for layer in 0..<3 {
                        var path = Path()
                        path.move(to: CGPoint(x: 0, y: size.height))
                        let base = size.height - CGFloat(24 - layer * 7)
                        var x: CGFloat = 0
                        while x <= size.width + 12 {
                            path.addLine(to: CGPoint(x: x, y: base + CGFloat(sin(Double(x) / Double(70 + layer * 18) + phase + Double(layer * 2))) * 6))
                            x += 12
                        }
                        path.addLine(to: CGPoint(x: size.width, y: size.height))
                        canvas.fill(path, with: .color(.teal2.opacity(0.1 + Double(layer) * 0.07)))
                    }
                }
            }
            .background(LinearGradient(colors: [.deepSea, .lagoon.opacity(0.4)], startPoint: .top, endPoint: .bottom))
            .ignoresSafeArea(edges: .top)
        }
    }
}

/// Opening animation: the boat sails in.
struct Splash: View {
    @State private var arrived = false

    var body: some View {
        ZStack {
            LinearGradient(colors: [.deepSea, Color(hex: 0x07303A)], startPoint: .top, endPoint: .bottom).ignoresSafeArea()
            VStack(spacing: 8) {
                Image(systemName: "sailboat.fill")
                    .font(.system(size: 96))
                    .foregroundStyle(LinearGradient(colors: [.coral, .sand], startPoint: .top, endPoint: .bottom))
                    .offset(x: arrived ? 0 : -300)
                    .rotationEffect(.degrees(arrived ? 0 : -12))
                Text("Dhoni").font(.largeTitle.bold())
                Text("Buses, islands and skies of the Maldives").foregroundStyle(Color.sand)
            }
        }
        .onAppear { withAnimation(.spring(duration: 1.0, bounce: 0.35)) { arrived = true } }
    }
}
