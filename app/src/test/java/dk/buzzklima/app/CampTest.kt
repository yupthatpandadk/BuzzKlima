package dk.buzzklima.app

import dk.buzzklima.app.data.Camp
import dk.buzzklima.app.data.Sky
import dk.buzzklima.app.data.Tilt
import dk.buzzklima.app.data.UsageModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CampTest {
    private val m = UsageModel.DEFAULT   // 0.43 + 0.09 per degree, in % per hour

    @Test fun needUsesTheCarsOwnRange() {
        assertEquals(30, Camp.need(40, 50, 100))       // 2 km per %: 20 + 10
        assertEquals(25, Camp.need(40, -1, -1))        // 2.7 km per %: 14.8 -> 15 + 10
        assertEquals(10, Camp.need(0, 50, 100))
        assertEquals(95, Camp.need(200, 50, 50))
    }

    @Test fun verdicts() {
        // 8 h at 20 inside, 0 outside: 2.23 % per hour, 17.84 % for the night
        fun n(b: Int, guard: Int? = 30, need: Int = 25) = Camp.night(b, 8.0, 20.0, 0.0, m, need, guard)
        assertEquals(62.16, n(80).end, 0.01)
        assertEquals(Camp.Verdict.GOOD, n(80).verdict)
        assertNull(n(80).warmest)
        assertEquals(2, n(80).nights)                    // 62.2 -> 44.3 -> below 30
        assertEquals(Camp.Verdict.GUARD, n(45).verdict)
        assertEquals(0, n(45).nights)
        assertEquals(Camp.Verdict.SHORT, n(45, null, 30).verdict)
        assertEquals(Camp.Verdict.TIGHT, n(50, null, 30).verdict)
        assertNull(n(35).warmest)
        val w = n(52, null, 30).warmest!!
        val use = m.forecast(8.0, w, 0.0); val more = m.forecast(8.0, w + 0.5, 0.0)
        assertTrue(52 - use - Camp.margin(m, use) >= 30)
        assertTrue(52 - more - Camp.margin(m, more) < 30)
        assertEquals(7, Camp.night(100, 1.0, 20.0, 19.0, m, 10, null).nights)
    }

    @Test fun sunAndMoon() {
        val noon = Instant.parse("2026-12-24T11:00:00Z").toEpochMilli()
        val set = Sky.sunAt(55.68, 12.57, noon, -0.833, true)!!
        val rise = Sky.sunAt(55.68, 12.57, noon, -0.833, false)!!
        assertEquals(Instant.parse("2026-12-24T14:40:00Z").toEpochMilli().toDouble(), set.toDouble(), 4 * 60_000.0)
        assertEquals(Instant.parse("2026-12-25T07:39:00Z").toEpochMilli().toDouble(), rise.toDouble(), 4 * 60_000.0)
        assertNull(Sky.sunAt(69.65, 18.96, Instant.parse("2026-06-21T11:00:00Z").toEpochMilli(), -0.833, true))
        assertEquals(0.5, Sky.moonAge(Instant.parse("2026-08-28T04:18:00Z").toEpochMilli()), 0.03)
        assertTrue(Sky.moonLit(0.5) == 100 && Sky.moonLit(0.0) == 0)
    }

    @Test fun nightReport() {
        val st = dk.buzzklima.app.data.SessionState(startBattery = 72, lastBattery = 44, lastRange = 132, restarts = 20, failures = 1, endedAt = 5)
        val r = dk.buzzklima.app.data.NightReport.from(st, 60)!!
        assertEquals(28, r.used); assertEquals(30, r.need); assertTrue(r.reaches)      // 3 km per %: 20 + 10
        assertTrue(!dk.buzzklima.app.data.NightReport.from(st, 120)!!.reaches)
        assertNull(dk.buzzklima.app.data.NightReport.from(st.copy(test = true), 60))
        assertNull(dk.buzzklima.app.data.NightReport.from(st.copy(active = true), 60))
        assertNull(dk.buzzklima.app.data.NightReport.from(st.copy(startBattery = -1), 60))
        val back = dk.buzzklima.app.data.SessionState.fromJson(st.copy(test = true, warnedShort = true).toJson())
        assertTrue(back.test && back.warnedShort && back.endedAt == 5L)
    }

    @Test fun chargers() {
        val c = dk.buzzklima.app.data.Chargers
        assertEquals("[out:json][timeout:20];nwr(around:15000,55.443,11.790)[\"amenity\"=\"charging_station\"];out center tags 300;", c.query(55.44321, 11.79, 15))
        assertEquals(111.2, c.distanceKm(55.0, 12.0, 56.0, 12.0), 0.1)
        fun n(lat: Double, tags: String) = """{"type":"node","lat":$lat,"lon":12.0,"tags":{$tags}}"""
        val json = """{"elements":[
            ${n(55.10, """"operator":"Clever","socket:type2_combo":"4","socket:type2_combo:output":"150 kW","socket:type2:output":"22 kW"""")},
            ${n(55.05, """"name":"P-hus","socket:type2":"2","socket:type2:output":"11000 W"""")},
            ${n(55.01, """"name":"Privat","access":"private"""")},
            ${n(55.01, """"name":"Elcykel","bicycle":"yes"""")},
            ${n(55.02, """"name":"Kun cykler","motorcar":"no","socket:type2":"1"""")},
            {"type":"way","center":{"lat":55.20,"lon":12.0},"tags":{"brand":"Ionity"}},
            {"type":"way","tags":{"name":"Uden position"}}]}"""
        val l = c.parse(json, 55.0, 12.0)
        assertEquals(listOf("P-hus", "Clever", "Ionity"), l.map { it.name })
        assertEquals(listOf(11, 150, 0), l.map { it.kw }); assertEquals(listOf(false, true, false), l.map { it.ccs })
        assertEquals(8, l[0].km)     // 5.56 km in a straight line, times 1.3
        assertTrue(c.parse("""{"elements":[]}""", 55.0, 12.0).isEmpty())
    }

    @Test fun map() {
        val tile = 256f
        // Ringsted at zoom 12, worked out separately with the formula in the OpenStreetMap wiki
        val c = dk.buzzklima.app.data.Camera(dk.buzzklima.app.data.Camera.x(11.79), dk.buzzklima.app.data.Camera.y(55.44), 12.0)
        assertEquals(dk.buzzklima.app.data.Tile(12, 2182, 1286), dk.buzzklima.app.data.Tiles.visible(c, 10f, 10f, tile).first())
        assertEquals(55.44, c.lat, 1e-9); assertEquals(11.79, c.lon, 1e-9)
        // Dragging right shows what is further west; the point under the fingers stays put while zooming
        assertTrue(c.moved(100f, 0f, tile).lon < c.lon)
        fun lonAt(k: dk.buzzklima.app.data.Camera, px: Float) = (k.x + px / k.world(tile)) * 360 - 180
        assertEquals(lonAt(c, 120f), lonAt(c.zoomed(1.7f, 120f, 40f, tile), 120f), 1e-9)
        val near = c.zoomed(1000f, 0f, 0f, tile)
        assertEquals(20.5, near.zoom, 0.0)
        assertTrue(dk.buzzklima.app.data.Tiles.visible(near, 1000f, 1000f, tile).all { it.z == 19 })   // no closer pictures exist
        // Every point is inside the padded view, and one side is used fully
        val pts = listOf(55.44 to 11.79, 55.50 to 11.90, 55.40 to 11.70)
        val f = dk.buzzklima.app.data.Camera.fit(pts, 1000f, 600f, tile, 50f)
        val off = pts.map { (la, lo) -> Math.abs(dk.buzzklima.app.data.Camera.x(lo) - f.x) * f.world(tile) to Math.abs(dk.buzzklima.app.data.Camera.y(la) - f.y) * f.world(tile) }
        assertTrue(off.all { it.first <= 450.01 && it.second <= 250.01 }); assertTrue(off.any { it.first > 449 || it.second > 249 })
        assertEquals(15.0, dk.buzzklima.app.data.Camera.fit(listOf(55.0 to 12.0), 1000f, 600f, tile, 50f).zoom, 0.0)
    }

    @Test fun levelling() {
        // right side 2 degrees high: raise both left wheels 160 cm * sin 2
        val t = Tilt.from(Math.sin(Math.toRadians(2.0)), 0.0, Math.cos(Math.toRadians(2.0)), 0.0, 0.0, 2.99)
        assertEquals(listOf(6, 0, 6, 0), t.lift); assertEquals(2.0, t.side, 0.01); assertTrue(!t.level)
        // front high: raise the rear
        assertEquals(listOf(0, 0, 10, 10), Tilt.from(0.0, 0.0349, 1.0, 0.0, 0.0, 2.99).lift)
        assertTrue(Tilt.from(0.03, 0.02, 1.0, 0.03, 0.02, 2.99).level)
    }

    @Test fun aNewLevelScalesTheOldRange() {
        val o = dk.buzzklima.app.data.CarStatus(battery = 80, range = 240)
        assertEquals(120, dk.buzzklima.app.data.CarStore.scaledRange(o, 40))
        assertEquals(240, dk.buzzklima.app.data.CarStore.scaledRange(o, -1))
        assertEquals(-1, dk.buzzklima.app.data.CarStore.scaledRange(o.copy(range = -1), 40))
    }
}
