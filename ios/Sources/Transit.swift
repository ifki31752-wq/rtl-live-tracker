import CoreLocation
import MapKit
import SwiftUI

/// The same endpoints rtl.mv uses. Positions are shown only where RTL reports them.
enum Service {
    static let base = "https://bo.rtl.mv:4455/maldives/api/"

    static func json(_ url: String, body: [String: String]? = nil) async throws -> Any {
        var request = URLRequest(url: URL(string: url)!, timeoutInterval: 15)
        if let body {
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        return try JSONSerialization.jsonObject(with: data)
    }

    static func routes() async throws -> [BusRoute] {
        let root = try await json(base + "booking/v2/bus/routedetails") as? [String: Any]
        let list = J.list(root?["routeResponse"]).compactMap { r -> BusRoute? in
            guard let code = J.text(r["code"]) else { return nil }
            let stops = J.list(r["busRouteStopList"]).compactMap { s -> Stop? in
                guard let code = J.text(s["code"]), let name = J.text(s["name"]),
                      let lat = J.number(s["latitude"]), let lon = J.number(s["longitude"]), inServiceArea(lat, lon) else { return nil }
                return Stop(code: code, name: name.trimmingCharacters(in: .whitespaces), lat: lat, lon: lon,
                            order: Int(J.number(s["order"]) ?? 0),
                            departures: J.list(s["timings"]).compactMap { J.text($0["timing"]) })
            }.sorted { $0.order < $1.order }
            return BusRoute(code: code, number: J.text(r["routeNumber"]) ?? code, name: J.text(r["name"]) ?? "",
                            color: J.text(r["color"]), fare: J.number(r["fare"]), stops: stops)
        }
        if list.isEmpty { throw URLError(.cannotParseResponse) }
        return list.sorted { (Int($0.number.dropFirst()) ?? 999) < (Int($1.number.dropFirst()) ?? 999) }
    }

    static func buses(_ route: String) async throws -> [Bus] {
        let root = try await json(base + "booking/v1/bus/livecoordinates", body: ["routeCode": route]) as? [String: Any]
        guard let list = root?["busList"] else { throw URLError(.cannotParseResponse) }
        return J.list(list).compactMap { b in
            guard let id = J.text(b["busCode"]), let lat = J.number(b["latitude"]), let lon = J.number(b["longitude"]),
                  inServiceArea(lat, lon) else { return nil }
            return Bus(id: "\(route)/\(id)", busId: id, plate: J.text(b["plateNumber"]) ?? "", routeCode: route, lat: lat, lon: lon, receivedAt: Date())
        }
    }

    /// Only each vehicle's nearest stop, and only up to 15 minutes, behaves like a countdown.
    static func arrivals(_ route: String) async throws -> [Arrival] {
        let root = try await json(base + "gps-engine/eta/all-stops-of-route", body: ["routeCode": route]) as? [String: Any]
        let rows = J.list(root?["inboundStopsETAList"]) + J.list(root?["outboundStopsETAList"])
        let parsed = rows.compactMap { e -> Arrival? in
            guard let vehicle = J.text(e["vehicleCode"]), let stop = J.text(e["stopCode"]), let text = J.text(e["eta"])?.lowercased(),
                  let order = J.number(e["stopOrder"]) else { return nil }
            var minutes = 0
            var label = "Arriving now"
            if !text.contains("entering the station") {
                guard let range = text.range(of: #"\d+(?=\s*min)"#, options: .regularExpression), let value = Int(text[range]),
                      text.hasPrefix("send in") || text.first?.isNumber == true else { return nil }
                minutes = value
                label = text.hasPrefix("send in") ? "Departs in \(value) min" : "\(max(value, 1)) min"
            }
            return Arrival(vehicle: vehicle, stopCode: stop, order: Int(order), minutes: minutes, label: label)
        }
        return Dictionary(grouping: parsed, by: \.vehicle).values
            .compactMap { $0.min { ($0.minutes, $0.order) < ($1.minutes, $1.order) } }
            .filter { $0.minutes <= 15 }
    }

    static func aircraft() async throws -> [Aircraft] {
        let root = try await json("https://api.adsb.lol/v2/point/4.19/73.53/100") as? [String: Any]
        return J.list(root?["ac"]).compactMap { a in
            guard let hex = J.text(a["hex"]), let lat = J.number(a["lat"]), let lon = J.number(a["lon"]),
                  (J.number(a["seen_pos"]) ?? 0) <= 90 else { return nil }
            let callsign = J.text(a["flight"])?.trimmingCharacters(in: .whitespaces) ?? ""
            let altitude = J.number(a["alt_baro"]).map { "\(Int($0)) ft" } ?? (J.text(a["alt_baro"]) ?? "")
            return Aircraft(id: hex, callsign: callsign.isEmpty ? hex : callsign, lat: lat, lon: lon, track: J.number(a["track"]) ?? 0, altitude: altitude)
        }
    }
}

@MainActor
final class Transit: ObservableObject {
    @Published var routes: [BusRoute] = []
    @Published var buses: [Bus] = []
    @Published var planes: [Aircraft] = []
    @Published var filter: String?
    @Published var error: String?
    @Published var updated: Date?
    @Published var showFlights = false

    var stops: [Stop] {
        var seen = Set<String>()
        return routes.flatMap(\.stops).filter { seen.insert($0.code).inserted }.sorted { $0.name < $1.name }
    }
    func route(_ code: String) -> BusRoute? { routes.first { $0.code == code } }

    func loadRoutes() async {
        do { routes = try await Service.routes(); error = nil }
        catch { self.error = "Can't reach RTL. Some networks block port 4455." }
    }

    /// Runs while the map is on screen; cancelled when it is left.
    func poll() async {
        while !Task.isCancelled {
            if routes.isEmpty { await loadRoutes() }
            let codes = filter.map { [$0] } ?? routes.map(\.code)
            let results = await withTaskGroup(of: [Bus]?.self) { group in
                for code in codes { group.addTask { try? await Service.buses(code) } }
                var all: [[Bus]?] = []
                for await result in group { all.append(result) }
                return all
            }
            if Task.isCancelled { return }
            if results.contains(where: { $0 != nil }) {
                withAnimation(.linear(duration: 1.2)) { buses = results.compactMap { $0 }.flatMap { $0 } }
                updated = Date()
                error = nil
            } else if !codes.isEmpty {
                buses = []
                error = "Live positions are unavailable."
            }
            try? await Task.sleep(for: .seconds(codes.count == 1 ? 11 : 20))
        }
    }

    func pollFlights() async {
        while showFlights && !Task.isCancelled {
            planes = (try? await Service.aircraft()) ?? []
            try? await Task.sleep(for: .seconds(10))
        }
        planes = []
    }
}

/// One location fix at a time, kept in memory only.
final class Locator: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    @Published var position: CLLocationCoordinate2D?

    override init() {
        super.init()
        manager.delegate = self
    }
    func locate() {
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        else { manager.requestLocation() }
    }
    func forget() { position = nil }
    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus == .authorizedWhenInUse && position == nil { manager.requestLocation() }
    }
    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) { position = locations.last?.coordinate }
    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {}
}
