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

    @Test fun levelling() {
        // right side 2 degrees high: raise both left wheels 160 cm * sin 2
        val t = Tilt.from(Math.sin(Math.toRadians(2.0)), 0.0, Math.cos(Math.toRadians(2.0)), 0.0, 0.0, 2.99)
        assertEquals(listOf(6, 0, 6, 0), t.lift); assertEquals(2.0, t.side, 0.01); assertTrue(!t.level)
        // front high: raise the rear
        assertEquals(listOf(0, 0, 10, 10), Tilt.from(0.0, 0.0349, 1.0, 0.0, 0.0, 2.99).lift)
        assertTrue(Tilt.from(0.03, 0.02, 1.0, 0.03, 0.02, 2.99).level)
    }
}
