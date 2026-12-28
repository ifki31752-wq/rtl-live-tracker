import MapKit
import SwiftUI

struct MapTab: View {
    @EnvironmentObject var transit: Transit
    @EnvironmentObject var locator: Locator
    @State private var camera: MapCameraPosition = .camera(MapCamera(
        centerCoordinate: .init(latitude: 4.1755, longitude: 73.5093), distance: 4000, heading: -20, pitch: 55))
    @State private var selected: Bus?

    var body: some View {
        Map(position: $camera) {
            ForEach(transit.routes.filter { transit.filter == nil || transit.filter == $0.code }) { route in
                MapPolyline(coordinates: route.stops.map(\.coordinate))
                    .stroke(Color.route(route.color).opacity(transit.filter == nil ? 0 : 0.9), lineWidth: 5)
                if transit.filter != nil {
                    ForEach(route.stops) { stop in
                        Annotation(stop.name, coordinate: stop.coordinate) { Circle().fill(.white).frame(width: 9, height: 9) }
                    }
                }
            }
            ForEach(transit.buses) { bus in
                Annotation(transit.route(bus.routeCode)?.number ?? "", coordinate: bus.coordinate) {
                    Button { selected = bus } label: {
                        Image(systemName: "bus.fill")
                            .padding(7)
                            .background(Color.route(transit.route(bus.routeCode)?.color), in: Circle())
                            .foregroundStyle(.white)
                            .shadow(radius: 4, y: 3)
                    }
                }
            }
            ForEach(transit.planes) { plane in
                Annotation("\(plane.callsign) \(plane.altitude)", coordinate: plane.coordinate) {
                    Image(systemName: "airplane").foregroundStyle(Color.sand).rotationEffect(.degrees(plane.track - 90))
                }
            }
            if let here = locator.position {
                Annotation("You", coordinate: here) { Circle().fill(Color.coral).stroke(.white, lineWidth: 3).frame(width: 18, height: 18) }
            }
        }
        .mapStyle(.standard(elevation: .realistic))
        .safeAreaInset(edge: .top) {
            VStack(spacing: 6) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        chip("✈ Flights", transit.showFlights) { transit.showFlights.toggle() }
                        chip("All", transit.filter == nil) { transit.filter = nil }
                        ForEach(transit.routes) { route in chip(route.number, transit.filter == route.code) { transit.filter = route.code } }
                    }
                    .padding(.horizontal)
                }
                Group {
                    if let error = transit.error { Text(error).foregroundStyle(Color.sand) }
                    else if let updated = transit.updated { Text("\(transit.buses.count) buses · updated \(updated.formatted(date: .omitted, time: .standard))") }
                    else { Text("Loading buses…") }
                }
                .font(.caption).padding(6).background(.thinMaterial, in: Capsule())
            }
        }
        .overlay(alignment: .bottomTrailing) {
            Button { locator.locate() } label: { Image(systemName: "location.fill").padding(14).background(.thinMaterial, in: Circle()) }
                .padding()
        }
        .sheet(item: $selected) { bus in
            VStack(alignment: .leading, spacing: 8) {
                Text("\(transit.route(bus.routeCode)?.number ?? "") · \(transit.route(bus.routeCode)?.name ?? "")").font(.headline)
                Text("Bus \(bus.busId) · \(bus.plate)")
                Text("Received from RTL at \(bus.receivedAt.formatted(date: .omitted, time: .standard)). RTL does not send its own GPS time.")
                    .font(.caption).foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding()
            .presentationDetents([.height(160)])
        }
        .onChange(of: locator.position?.latitude) {
            if let here = locator.position { withAnimation { camera = .camera(MapCamera(centerCoordinate: here, distance: 1500, pitch: 55)) } }
        }
        .task(id: transit.filter) { await transit.poll() }
        .task(id: transit.showFlights) { await transit.pollFlights() }
    }

    private func chip(_ title: String, _ on: Bool, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).padding(.horizontal, 12).padding(.vertical, 6)
                .background(on ? Color.teal2 : Color.deepSea.opacity(0.85), in: Capsule())
                .foregroundStyle(on ? Color.deepSea : .white)
        }
    }
}

struct RoutesTab: View {
    @EnvironmentObject var transit: Transit
    @State private var query = ""

    var body: some View {
        NavigationStack {
            List {
                if let error = transit.error { Text(error).foregroundStyle(Color.sand) }
                ForEach(transit.routes.filter { r in
                    query.isEmpty || r.number.localizedCaseInsensitiveContains(query) || r.name.localizedCaseInsensitiveContains(query)
                        || r.stops.contains { $0.name.localizedCaseInsensitiveContains(query) }
                }) { route in
                    NavigationLink { RouteDetail(route: route) } label: {
                        HStack {
                            Text(route.number).bold().padding(6).background(Color.route(route.color), in: RoundedRectangle(cornerRadius: 8))
                            VStack(alignment: .leading) {
                                Text(route.name)
                                if let fare = route.fare { Text("MVR \(Int(fare))").font(.caption).foregroundStyle(.secondary) }
                            }
                        }
                    }
                }
            }
            .searchable(text: $query, prompt: "Route or stop")
            .navigationTitle("Routes")
            .task { if transit.routes.isEmpty { await transit.loadRoutes() } }
            .refreshable { await transit.loadRoutes() }
        }
    }
}

struct RouteDetail: View {
    let route: BusRoute
    @State private var arrivals: [Arrival] = []

    var body: some View {
        List(route.stops) { stop in
            HStack {
                VStack(alignment: .leading) {
                    Text(stop.name)
                    if let next = nextDeparture(stop) { Text("Timetable: \(next)").font(.caption).foregroundStyle(.secondary) }
                }
                Spacer()
                if let arrival = arrivals.filter({ $0.stopCode == stop.code }).min(by: { $0.minutes < $1.minutes }) {
                    Text(arrival.label).foregroundStyle(Color.teal2).bold()
                }
            }
        }
        .navigationTitle(route.number)
        .task {
            while !Task.isCancelled {
                arrivals = (try? await Service.arrivals(route.code)) ?? []
                try? await Task.sleep(for: .seconds(20))
            }
        }
    }

    private func nextDeparture(_ stop: Stop) -> String? {
        let format = DateFormatter()
        format.locale = Locale(identifier: "en_US_POSIX")
        format.timeZone = TimeZone(identifier: "Indian/Maldives")
        format.dateFormat = "HH:mm:ss"
        let now = format.string(from: Date())
        return stop.departures.filter { $0 >= now }.min().map { String($0.prefix(5)) }
    }
}

struct MeTab: View {
    @EnvironmentObject var store: IslandStore
    @EnvironmentObject var locator: Locator

    private let documents = [("privacy", "Privacy Policy"), ("terms", "Terms and Conditions"), ("location", "Location Data Policy"),
        ("analytics", "Cookie and Analytics Policy"), ("retention", "Data Retention Policy"), ("community", "Community Guidelines"),
        ("acceptable-use", "Acceptable Use Policy"), ("security", "Security and Data Breach Policy"),
        ("third-parties", "Third-Party Services"), ("copyright", "Copyright and Attribution")]

    private var rank: String {
        switch store.visited.count {
        case 100...: "Ocean legend"
        case 50...: "Atoll master"
        case 20...: "Navigator"
        case 5...: "Island hopper"
        case 1...: "Explorer"
        default: "Newcomer"
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                WaveHeader(title: "Guest traveller", subtitle: "\(rank) · \(store.visited.count) visited · \(store.saved.count) saved")
                List {
                    if !store.visited.isEmpty {
                        Section("Island passport") {
                            let groups = Dictionary(grouping: store.islands.filter { !$0.atoll.isEmpty }, by: \.atoll)
                            ForEach(groups.keys.sorted(), id: \.self) { atoll in
                                let all = groups[atoll] ?? []
                                let done = all.filter { store.visited.contains($0.id) }.count
                                if done > 0 {
                                    ProgressView(value: Double(done), total: Double(all.count)) { Text("\(atoll) · \(done) of \(all.count)") }
                                }
                            }
                        }
                    }
                    Section("Privacy") {
                        Text("No account, analytics or ads in the iPhone version. Saved islands stay on this phone.")
                        Button("Forget my location") { locator.forget() }
                        Button("Clear saved and visited islands") { store.saved = []; store.visited = [] }
                    }
                    Section("Legal") {
                        ForEach(documents, id: \.0) { key, title in NavigationLink(title) { LegalView(key: key, title: title) } }
                    }
                    Text("Independent, non-commercial app. Not an official application of RTL, MTCC or the Government of Maldives. Positions and times may be delayed, inaccurate or unavailable.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct LegalView: View {
    let key: String, title: String

    private var text: String {
        let url = Bundle.main.url(forResource: key, withExtension: "txt", subdirectory: "legal")
        return url.flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "This document could not be loaded."
    }

    var body: some View {
        ScrollView {
            Text("iPhone version: there are no accounts, messaging, usage counts or notifications, so parts of this document about them apply only to Android.\n\n\(text)")
                .padding()
        }
        .navigationTitle(title)
    }
}
