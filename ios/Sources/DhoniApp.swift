import SwiftUI

@main
struct DhoniApp: App {
    @StateObject private var transit = Transit()
    @StateObject private var islands = IslandStore()
    @StateObject private var locator = Locator()
    @State private var splash = true

    var body: some Scene {
        WindowGroup {
            ZStack {
                TabView {
                    MapTab().tabItem { Label("Map", systemImage: "map.fill") }
                    RoutesTab().tabItem { Label("Routes", systemImage: "bus.fill") }
                    IslandsView().tabItem { Label("Islands", systemImage: "beach.umbrella.fill") }
                    MeTab().tabItem { Label("Me", systemImage: "person.fill") }
                }
                if splash { Splash().transition(.opacity.combined(with: .scale(scale: 1.1))) }
            }
            .tint(.teal2)
            .preferredColorScheme(.dark)
            .environmentObject(transit)
            .environmentObject(islands)
            .environmentObject(locator)
            .task {
                try? await Task.sleep(for: .seconds(1.6))
                withAnimation(.easeInOut(duration: 0.4)) { splash = false }
            }
        }
    }
}
