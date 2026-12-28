import CoreLocation
import SwiftUI

struct Island: Identifiable {
    let id: String, name: String, dhivehi: String, atoll: String
    let coordinate: CLLocationCoordinate2D
    let length: Int, width: Int, population: Int
    let settlement: Bool
    let counts: [String: Int]
    let places: [(kind: String, name: String)]

    /// A reading of what is mapped there, not an official classification.
    var kind: String {
        if settlement || counts["school"] != nil || counts["police"] != nil || (counts["mosque"] != nil && counts["resort"] == nil) { return "Local island" }
        if counts["airport"] != nil { return "Airport" }
        if counts["resort"] != nil || counts["hotel"] != nil { return "Resort island" }
        return "Island"
    }
}

@MainActor
final class IslandStore: ObservableObject {
    @Published var islands: [Island] = []
    @Published var saved: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "saved") ?? []) {
        didSet { UserDefaults.standard.set(Array(saved), forKey: "saved") }
    }
    @Published var visited: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "visited") ?? []) {
        didSet { UserDefaults.standard.set(Array(visited), forKey: "visited") }
    }

    init() {
        guard let url = Bundle.main.url(forResource: "islands", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let list = try? JSONSerialization.jsonObject(with: data) else { return }
        islands = J.list(list).compactMap { o in
            guard let name = J.text(o["n"]), let lat = J.number(o["y"]), let lon = J.number(o["x"]) else { return nil }
            return Island(
                id: String(format: "%@|%.3f|%.3f", name, lat, lon), name: name, dhivehi: J.text(o["d"]) ?? "", atoll: J.text(o["a"]) ?? "",
                coordinate: .init(latitude: lat, longitude: lon),
                length: Int(J.number(o["l"]) ?? 0), width: Int(J.number(o["w"]) ?? 0), population: Int(J.number(o["p"]) ?? 0),
                settlement: (o["t"] as? Bool) ?? false,
                counts: (o["c"] as? [String: Any])?.compactMapValues { J.number($0).map { Int($0) } } ?? [:],
                places: J.list(o["s"]).compactMap { s in
                    guard let k = J.text(s["k"]), let n = J.text(s["n"]) else { return nil }
                    return (k, n)
                })
        }
    }

    func toggle(_ set: ReferenceWritableKeyPath<IslandStore, Set<String>>, _ id: String) {
        withAnimation(.bouncy) {
            if self[keyPath: set].contains(id) { self[keyPath: set].remove(id) } else { self[keyPath: set].insert(id) }
        }
    }
}

private let maleCentre = CLLocationCoordinate2D(latitude: 4.1755, longitude: 73.5093)

struct IslandsView: View {
    @EnvironmentObject var store: IslandStore
    @EnvironmentObject var locator: Locator
    @State private var query = ""
    @State private var filter = "All"
    @State private var nearest = false

    private var shown: [Island] {
        let list = store.islands.filter { i in
            (query.isEmpty || i.name.localizedCaseInsensitiveContains(query) || i.atoll.localizedCaseInsensitiveContains(query)) &&
                (filter == "All" || (filter == "Saved" && store.saved.contains(i.id)) || (filter == "Visited" && store.visited.contains(i.id)) || i.kind.hasPrefix(filter))
        }
        guard nearest else { return list }
        let from = locator.position ?? maleCentre
        return list.sorted { distance(from, $0.coordinate) < distance(from, $1.coordinate) }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                WaveHeader(title: "Islands", subtitle: "\(store.islands.count) named islands · \(store.visited.count) visited")
                Picker("Filter", selection: $filter) {
                    ForEach(["All", "Local", "Resort", "Airport", "Saved", "Visited"], id: \.self) { Text($0) }
                }
                .pickerStyle(.segmented).padding(8)
                Toggle(locator.position == nil ? "Sort: nearest to Malé" : "Sort: nearest to me", isOn: $nearest).padding(.horizontal)
                List {
                    ForEach(Array(shown.enumerated()), id: \.offset) { _, island in
                        NavigationLink { IslandDetail(island: island) } label: {
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(island.name + (store.visited.contains(island.id) ? "  ✓" : ""))
                                    Text("\(island.kind) · \(island.atoll)").font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                Text(distanceText(distance(locator.position ?? maleCentre, island.coordinate))).font(.caption).foregroundStyle(Color.sand)
                            }
                        }
                    }
                    Text("Island data © OpenStreetMap contributors (ODbL). Some islands or details may be missing or wrong.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                .listStyle(.plain)
            }
            .background(Color.deepSea)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Island or atoll")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct IslandDetail: View {
    let island: Island
    @EnvironmentObject var store: IslandStore
    @State private var weather: [String] = []
    @State private var failed = false

    var body: some View {
        List {
            Section {
                Button(store.visited.contains(island.id) ? "✓ Visited" : "Mark visited") { store.toggle(\.visited, island.id) }
                Button(store.saved.contains(island.id) ? "★ Saved" : "☆ Save") { store.toggle(\.saved, island.id) }
                Link("Directions in Apple Maps", destination: URL(string: "https://maps.apple.com/?daddr=\(island.coordinate.latitude),\(island.coordinate.longitude)")!)
                ShareLink("Share", item: "\(island.name), \(island.atoll) https://maps.apple.com/?ll=\(island.coordinate.latitude),\(island.coordinate.longitude)")
            }
            Section("Weather") {
                if failed { Text("Weather is unavailable right now.") }
                else if weather.isEmpty { ProgressView() }
                ForEach(weather, id: \.self) { Text($0) }
                Text("Open-Meteo.com (CC BY 4.0). A forecast, not marine safety advice.").font(.caption).foregroundStyle(.secondary)
            }
            Section("About") {
                if !island.dhivehi.isEmpty { LabeledContent("Dhivehi", value: island.dhivehi) }
                LabeledContent("Type", value: island.kind)
                LabeledContent("Atoll", value: island.atoll)
                if island.length > 20 { LabeledContent("Size", value: "about \(distanceText(Double(island.length))) × \(distanceText(Double(island.width)))") }
                if island.population > 0 { LabeledContent("Population (as mapped)", value: "\(island.population)") }
                LabeledContent("From Malé", value: distanceText(distance(maleCentre, island.coordinate)))
            }
            if !island.counts.isEmpty {
                Section("What's mapped here") {
                    ForEach(island.counts.sorted { $0.value > $1.value }, id: \.key) { kind, count in
                        DisclosureGroup("\(kind.replacingOccurrences(of: "_", with: " ").capitalized): \(count)") {
                            ForEach(Array(island.places.filter { $0.kind == kind }.enumerated()), id: \.offset) { Text($0.element.name) }
                        }
                    }
                }
            }
            Section("Emergency") {
                ForEach([("Police", "119"), ("Ambulance", "102"), ("Fire", "118"), ("Coast guard", "191")], id: \.1) { name, number in
                    Link("\(name) \(number)", destination: URL(string: "tel:\(number)")!)
                }
            }
        }
        .navigationTitle(island.name)
        .task { await loadWeather() }
    }

    private func loadWeather() async {
        let at = "latitude=\(island.coordinate.latitude)&longitude=\(island.coordinate.longitude)"
        do {
            let root = try await Service.json("https://api.open-meteo.com/v1/forecast?\(at)&current=temperature_2m,wind_speed_10m&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=Indian%2FMaldives") as? [String: Any]
            let now = root?["current"] as? [String: Any]
            let daily = root?["daily"] as? [String: Any]
            guard let temperature = J.number(now?["temperature_2m"]), let wind = J.number(now?["wind_speed_10m"]) else { failed = true; return }
            var lines = ["Now \(Int(temperature))°C · wind \(Int(wind)) km/h"]
            let days = daily?["time"] as? [String] ?? []
            let high = daily?["temperature_2m_max"] as? [Any] ?? []
            let low = daily?["temperature_2m_min"] as? [Any] ?? []
            let rain = daily?["precipitation_probability_max"] as? [Any] ?? []
            for i in days.indices.prefix(5) where i < high.count && i < low.count {
                let chance = i < rain.count ? J.number(rain[i]).map { " · rain \(Int($0))%" } ?? "" : ""
                lines.append("\(days[i].dropFirst(5)): \(Int(J.number(low[i]) ?? 0))° / \(Int(J.number(high[i]) ?? 0))°\(chance)")
            }
            if let sea = try? await Service.json("https://marine-api.open-meteo.com/v1/marine?\(at)&current=wave_height") as? [String: Any],
               let wave = J.number((sea["current"] as? [String: Any])?["wave_height"]) {
                lines.insert(String(format: "Waves %.1f m", wave), at: 1)
            }
            weather = lines
        } catch { failed = true }
    }
}
