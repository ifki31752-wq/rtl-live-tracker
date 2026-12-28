package mv.rtltracker

import kotlinx.serialization.json.Json
import mv.rtltracker.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalTime

/** The inline JSON below is test input in RTL's response format, never shown in the app. */
class CoreTest {
    private fun json(s: String) = Json.parseToJsonElement(s)
    private val a = GeoPoint2(4.1700, 73.5050)
    private val b = GeoPoint2(4.1700, 73.5100)
    private val c = GeoPoint2(4.1700, 73.5200)
    private fun stop(code: String, p: GeoPoint2, order: Int) = Stop(code, code, p, order, emptyList())
    private val loop = Route("1", "R1", "Test", null, null, false, "Home",
        listOf(stop("A", a, 1), stop("B", b, 2), stop("C", c, 3), stop("B2", b, 4), stop("A2", a, 5)))

    @Test fun parsesRoutesAndSkipsBadStops() {
        val routes = Parsing.routes(json("""{"routeResponse":[{"code":"133","routeNumber":"R1","name":"X","fare":10.0,
            "isMiniBusRoute":0,"color":null,"busRouteStopList":[
            {"code":"103","name":"T ","order":1,"latitude":"4.169366","longitude":"73.504676","timings":[{"order":1,"timing":"12:30:00"}]},
            {"code":"bad","name":"Zero","order":2,"latitude":"0","longitude":"0","timings":null}]}]}"""))
        assertEquals(1, routes.single().stops.size)
        assertEquals("T", routes[0].stops[0].name)
        assertNull(routes[0].colorHex)
    }

    @Test(expected = Parsing.FormatException::class)
    fun changedEnvelopeIsAnError() { Parsing.buses(json("""{"something":[]}""")) }

    @Test fun nullBusListMeansNoBuses() = assertTrue(Parsing.buses(json("""{"busList":null}""")).isEmpty())

    @Test fun parsesShape() {
        val lines = Parsing.shape(json("""{"roadShape":{"features":[{"geometry":{"type":"MultiLineString",
            "coordinates":[[[73.50,4.17],[73.51,4.17]]]}}]}}"""))
        assertEquals(4.17, lines.single().first().lat, 1e-9)
    }

    @Test fun trackerIgnoresJitterAndDetectsMovement() {
        val t = BusTracker()
        t.update("1", listOf(RawBus("C1", "C1", a)), 0)
        val jitter = t.update("1", listOf(RawBus("C1", "C1", GeoPoint2(a.lat, a.lon + 0.00002))), 11_000).single()
        assertNull(jitter.bearing)
        assertEquals(0L, jitter.movedAt)
        val moved = t.update("1", listOf(RawBus("C1", "C1", b)), 22_000).single()
        assertEquals(90.0, moved.bearing!!, 0.5)
        assertEquals(Motion.MOVING, BusTracker.motion(moved, 22_000))
    }

    @Test fun staleBusesExpireAndInvalidFixesAreDropped() {
        val t = BusTracker()
        assertTrue(t.update("1", listOf(RawBus("Z", "Z", GeoPoint2(0.0, 0.0))), 0).isEmpty())
        val bus = t.update("1", listOf(RawBus("C1", "C1", a)), 0).single()
        assertTrue(BusTracker.isStale(bus, 61_000))
        assertTrue(t.snapshot(301_000).isEmpty())
    }

    @Test fun directionFollowsTheLoop() {
        val outbound = TrackedBus("x", "x", "1", GeoPoint2(4.17, 73.507), 0, 0, 0, 90.0)
        assertEquals("C", Direction.infer(outbound, loop)!!.towards)
        assertEquals("B", Direction.infer(outbound, loop)!!.nextStop.code)
        val back = outbound.copy(position = GeoPoint2(4.17, 73.515), bearing = 270.0)
        assertEquals("Home", Direction.infer(back, loop)!!.towards)
        assertNull(Direction.infer(outbound.copy(bearing = null), loop))
    }

    @Test fun onlyNearestStopPerVehicleIsReliable() {
        val rows = listOf(EtaRow("C1", "B", 5, "23 Minutes "), EtaRow("C1", "A", 2, "5 Minutes "),
            EtaRow("C2", "C", 9, "Entering the station"), EtaRow("C3", "C", 9, "soon"),
            EtaRow("C4", "C", 9, "54 Minutes "))
        val result = Arrivals.reliable(rows).associate { it.first.vehicle to it.first.stopCode }
        assertEquals(mapOf("C1" to "A", "C2" to "C"), result)
        assertEquals(EtaKind.DISPATCH, Arrivals.parse("Send in 5 minutes")!!.kind)
    }

    @Test fun upcomingDeparturesOnly() = assertEquals(
        listOf("12:00", "12:20"),
        Arrivals.upcoming(listOf("12:20:00", "11:00:00", "12:00:00", "bad"), LocalTime.of(11, 30)),
    )
}

class PlannerTest {
    private fun stop(code: String, lon: Double, lat: Double = 4.17) = Stop(code, code, GeoPoint2(lat, lon), 0, emptyList())
    private fun route(code: String, vararg stops: Stop) =
        Route(code, "R$code", code, null, null, false, null, stops.toList())
    private val a = stop("A", 73.500)
    private val b = stop("B", 73.505)
    private val c = stop("C", 73.510)
    private val d = stop("D", 73.520)

    @Test fun directRideRespectsDirection() {
        val r = route("1", a, b, c)
        assertEquals(2, Planner.plan(listOf(r), a, c).single().legs.single().stops)
        assertTrue(Planner.plan(listOf(r), c, a).isEmpty())
    }

    @Test fun loopWrapsAround() {
        val loop = route("1", a, b, c, a)
        assertEquals(2, Planner.ride(loop, c, b)!!.stops)
    }

    @Test fun offersOneChange() {
        val trip = Planner.plan(listOf(route("1", a, b), route("2", b, c, d)), a, d).single()
        assertEquals(listOf("1", "2"), trip.legs.map { it.route.code })
    }

    @Test fun alertNeedsABusHeadingTowardsTheStop() {
        val bus = TrackedBus("x", "x", "1", GeoPoint2(4.17, 73.503), 0, 0, 0, 90.0)
        assertTrue(Alerts.approaching(bus, b.position))
        assertFalse(Alerts.approaching(bus.copy(bearing = 270.0), b.position))
        assertFalse(Alerts.approaching(bus, d.position))
    }
}

class FlightTest {
    @Test fun parsesAndDropsOldPositions() {
        val json = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"ac":[{"hex":"a","flight":"TEST1 ","lat":4.2,"lon":73.5,"alt_baro":"ground","seen_pos":2},
               {"hex":"b","lat":4.2,"lon":73.5,"alt_baro":3000,"seen_pos":500},{"hex":"c"}]}""",
        )
        val flight = Flights.parse(json).single()
        assertEquals("TEST1", flight.callsign)
        assertTrue(flight.onGround)
    }

    @Test fun busShapePointsAlongHeading() {
        val c = GeoPoint2(4.17, 73.5)
        val east = BusShape.rectangle(c, 90.0, 100.0, 40.0)
        val length = Geo.distance(east[1], east[2])
        assertEquals(100.0, length, 1.0)
        assertTrue(east[0].lon > c.lon)
        assertEquals(east.first(), east.last())
    }
}

class CommunityTest {
    @org.junit.Test
    fun handlesAreCleanedAndChecked() {
        org.junit.Assert.assertEquals("ali_7", mv.rtltracker.core.Community.cleanHandle(" @Ali_7 "))
        org.junit.Assert.assertFalse(mv.rtltracker.core.Community.validHandle("a/b"))
        org.junit.Assert.assertFalse(mv.rtltracker.core.Community.validHandle("ab"))
    }

    @org.junit.Test
    fun latestMessagePerPerson() {
        val json = kotlinx.serialization.json.Json.parseToJsonElement(
            """[{"id":3,"other":"bob","mine":true,"body":"c","created_at":"x"},
               {"id":2,"other":"amy","mine":false,"body":"b","created_at":"x"},
               {"id":1,"other":"bob","mine":false,"body":"a","created_at":"x"},
               {"id":4,"other":null,"mine":false,"body":"ghost"}]""",
        )
        val all = mv.rtltracker.core.Community.messages(json)
        org.junit.Assert.assertEquals(3, all.size)
        org.junit.Assert.assertEquals(listOf("c", "b"), mv.rtltracker.core.Community.conversations(all).map { it.body })
    }

    @org.junit.Test
    fun switchesDefaultOnWhenUnreadable() {
        org.junit.Assert.assertEquals(mapOf("buses" to false), mv.rtltracker.core.Community.switches("""[{"key":"buses","enabled":false}]"""))
        org.junit.Assert.assertTrue(mv.rtltracker.core.Community.switches("nonsense").isEmpty())
    }
}

class IslandTest {
    private val json = """[{"n":"A","d":"","a":"North","y":4.1,"x":73.5,"l":500,"w":300,"p":0,"t":false,"c":{"school":1},"s":[]},
        {"n":"B","d":"","a":"North","y":4.3,"x":73.5,"l":500,"w":300,"p":0,"t":false,"c":{"hotel":2,"mosque":1,"resort":1},"s":[{"k":"hotel","n":"H","y":4.3,"x":73.5}]}]"""

    @org.junit.Test
    fun parsesAndClassifies() {
        val list = mv.rtltracker.core.Islands.parse(json)
        org.junit.Assert.assertEquals(listOf(mv.rtltracker.core.IslandKind.LOCAL, mv.rtltracker.core.IslandKind.RESORT), list.map { it.kind })
        org.junit.Assert.assertEquals("H", list[1].places.single().name)
    }

    @org.junit.Test
    fun ferriesNearEitherEnd() {
        val island = mv.rtltracker.core.Islands.parse(json)[0]
        val ferries = mv.rtltracker.core.Islands.ferries("""[{"n":"Line","g":[[4.2,73.6],[4.1001,73.5]]},{"n":"Far","g":[[5,73],[5.1,73]]}]""")
        org.junit.Assert.assertEquals(listOf("Line"), mv.rtltracker.core.Islands.ferriesAt(island, ferries))
    }

    @org.junit.Test
    fun weatherAndSea() {
        val w = mv.rtltracker.core.Islands.weather(
            """{"current":{"temperature_2m":29.4,"wind_speed_10m":12,"wind_direction_10m":270,"weather_code":2},
               "daily":{"time":["2026-12-29"],"temperature_2m_max":[31],"temperature_2m_min":[27],"sunrise":["2026-12-29T06:07"],"sunset":["2026-12-29T18:05"]}}""",
        )!!
        org.junit.Assert.assertEquals("06:07", w.days.single().sunrise)
        org.junit.Assert.assertNull(mv.rtltracker.core.Islands.sea("""{"current":{"wave_height":null}}"""))
    }

    @org.junit.Test
    fun shippedDataLoads() {
        val file = java.io.File(System.getProperty("islands") ?: "src/main/assets/islands.json")
        if (file.exists()) org.junit.Assert.assertTrue(mv.rtltracker.core.Islands.parse(file.readText()).size > 500)
    }
}
