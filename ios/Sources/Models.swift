import CoreLocation
import Foundation

struct Stop: Identifiable, Hashable {
    let code: String, name: String
    let lat: Double, lon: Double
    let order: Int
    let departures: [String]
    var id: String { code }
    var coordinate: CLLocationCoordinate2D { .init(latitude: lat, longitude: lon) }
}

struct BusRoute: Identifiable, Hashable {
    let code: String, number: String, name: String
    let color: String?
    let fare: Double?
    let stops: [Stop]
    var id: String { code }
}

struct Bus: Identifiable, Hashable {
    let id: String, busId: String, plate: String, routeCode: String
    var lat: Double, lon: Double
    var receivedAt: Date
    var coordinate: CLLocationCoordinate2D { .init(latitude: lat, longitude: lon) }
}

struct Arrival: Identifiable {
    let id = UUID()
    let vehicle: String, stopCode: String
    let order: Int, minutes: Int
    let label: String
}

struct Aircraft: Identifiable {
    let id: String, callsign: String
    let lat: Double, lon: Double, track: Double
    let altitude: String
    var coordinate: CLLocationCoordinate2D { .init(latitude: lat, longitude: lon) }
}

/// Tolerant readers: values may arrive as strings or numbers.
enum J {
    static func text(_ value: Any?) -> String? {
        if let s = value as? String { return s }
        if let n = value as? NSNumber { return n.stringValue }
        return nil
    }
    static func number(_ value: Any?) -> Double? { text(value).flatMap(Double.init) }
    static func list(_ value: Any?) -> [[String: Any]] { (value as? [Any])?.compactMap { $0 as? [String: Any] } ?? [] }
}

/// Greater Malé, matching the Android app.
func inServiceArea(_ lat: Double, _ lon: Double) -> Bool {
    (4.14...4.26).contains(lat) && (73.46...73.58).contains(lon)
}

func distance(_ a: CLLocationCoordinate2D, _ b: CLLocationCoordinate2D) -> Double {
    CLLocation(latitude: a.latitude, longitude: a.longitude).distance(from: CLLocation(latitude: b.latitude, longitude: b.longitude))
}

func distanceText(_ metres: Double) -> String {
    metres < 1000 ? "\(Int(metres)) m" : String(format: "%.1f km", metres / 1000)
}
