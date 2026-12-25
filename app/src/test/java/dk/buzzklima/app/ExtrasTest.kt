package dk.buzzklima.app

import dk.buzzklima.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExtrasTest {
    private fun at(s: String) = LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun places() {
        val q = Places.query(mapOf(Place.Kind.CAMP to Area(54.5, 8.0, 57.8, 12.7), Place.Kind.WATER to Area.around(55.0, 12.0, 11.12)))
        assertEquals("[out:json][timeout:40];(nwr[\"tourism\"=\"camp_site\"](54.500,8.000,57.800,12.700);nwr[\"amenity\"=\"drinking_water\"](54.900,11.826,55.100,12.174););out center tags 5000;", q)
        fun el(lat: Double, tags: String, center: Boolean = false) =
            if (center) """{"type":"way","center":{"lat":$lat,"lon":12.0},"tags":{$tags}}""" else """{"type":"node","lat":$lat,"lon":12.0,"tags":{$tags}}"""
        val l = Places.parse("""{"elements":[""" + listOf(
            el(55.1, """"tourism":"camp_site","name":"Skovly","fee":"yes","power_supply":"yes","toilets":"yes"""", true),
            el(55.02, """"amenity":"parking","motorhome":"designated","fee":"no""""),
            el(55.01, """"amenity":"drinking_water""""),
            el(55.03, """"amenity":"toilets","access":"customers""""),
            el(55.03, """"tourism":"camp_site","access":"private""""),
            el(55.03, """"tourism":"camp_site","caravans":"no""""),
            el(55.04, """"amenity":"sanitary_dump_station""""),
        ).joinToString(",") + "]}", 55.0, 12.0)
        assertEquals(listOf(Place.Kind.WATER, Place.Kind.MOTORHOME, Place.Kind.DUMP, Place.Kind.CAMP), l.map { it.kind })
        assertEquals("Skovly", l.last().name); assertEquals(15, l.last().km)     // 11.1 km x 1.3
        assertEquals(setOf(Place.Has.FEE, Place.Has.POWER, Place.Has.TOILET), l.last().has)
        assertEquals(setOf(Place.Has.FREE), l[1].has)
    }

    @Test fun listAsTextAndBack() {
        val l = listOf("Kaffe" to true, "Varme sokker" to false)
        assertEquals(l, ItemStore.fromText(ItemStore.toText("Pakkeliste", l)))
        assertEquals(listOf("a b" to true, "c" to false, "d" to false), ItemStore.fromText("Hej!\n[x] a b \r\n - c\n[ ] d\n☑ A B\nvi ses"))
        assertTrue(ItemStore.fromText("just a message").isEmpty())
    }

    @Test fun trips() {
        val now = at("2026-12-27T10:00")
        val t = Trip(1, "Jul", at("2026-12-24T18:00"))
        assertEquals(3, t.nights(now))
        assertTrue(t.has(at("2026-12-24T09:00"), now)); assertFalse(t.has(at("2026-12-23T23:59"), now))
        val done = t.copy(end = at("2026-12-26T08:00"))
        assertEquals(2, done.nights(now)); assertFalse(done.has(at("2026-12-27T01:00"), now))
        assertEquals(3, done.shiftEnd(1, now).nights(now))
        assertEquals(done.shiftEnd(1, now), done.shiftEnd(1, now).shiftEnd(1, now))          // not after today
        assertEquals(0, done.shiftStart(2, now).nights(now)); assertEquals(done, done.shiftStart(3, now))
        fun n(s: String, a: Int, b: Int) = SessionRecord(at(s), at(s) + 8 * 3_600_000, a, b, 20.0, 0.0, 10, 0)
        val all = listOf(n("2026-12-24T22:00", 80, 60), n("2026-12-25T22:00", 60, 45), n("2026-12-26T22:00", 40, 90), n("2026-12-20T22:00", 90, 60))
        assertEquals(35 to 2, t.used(all, now)); assertNull(t.used(emptyList(), now))
    }

    private val content = Backup.Content(
        listOf(Spot("Møn", 54.9, 12.5, 5, 4, "roligt", "123.jpg")), listOf(Trip(7, "Jul", 1, 2, "fin", listOf("456_789.jpg"))),
        listOf(PackItem("bed", "", 0, true)), listOf(PackItem("u1", "Tæppe", 2, false)),
        listOf(SessionRecord(1, 2, 80, 60, 20.0, 1.0, 3, 0)), listOf(PresetStore.builtIns[0].copy(id = "u9", name = "Min", builtIn = false)),
        mapOf("carName" to "Buzz", "targetTemp" to 20.5f, "chargerKm" to 33, "weatherEnabled" to true),
    )
    private fun temp() = File.createTempFile("backup", "").let { it.delete(); it.mkdirs(); it }

    @Test fun backupComesBackTheSame() {
        val dir = temp()
        File(dir, "s").mkdirs(); File(dir, "t").mkdirs(); File(dir, "s/123.jpg").writeText("one"); File(dir, "t/456_789.jpg").writeText("two")
        val out = ByteArrayOutputStream(); Backup.pack(content, out, File(dir, "s"), File(dir, "t"))
        val back = File(dir, "back")
        assertEquals(content, Backup.unpack(ByteArrayInputStream(out.toByteArray()), back))
        assertEquals("one", File(back, "spots/123.jpg").readText()); assertEquals("two", File(back, "trips/456_789.jpg").readText())
        dir.deleteRecursively()
    }

    @Test fun badBackupsCantDoHarm() {
        fun zip(vararg f: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> f.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
        val dir = temp(); val inside = File(dir, "a/b")
        for (bad in listOf(zip(), zip("backup.json" to "{}"), zip("backup.json" to "x"), "hello".toByteArray(), zip("backup.json" to """{"app":"BuzzKlima","version":2}""")))
            try { Backup.unpack(ByteArrayInputStream(bad), inside); fail() } catch (_: Exception) {}
        val c = Backup.unpack(ByteArrayInputStream(zip(
            "spots/../../evil.jpg" to "x", "../evil.jpg" to "x", "spots/evil.xml" to "x",
            "backup.json" to """{"app":"BuzzKlima","version":1,"spots":[{"n":"a","lat":999,"lon":0,"at":1},{"n":"b","lat":1,"lon":2,"at":3,"ph":"../../x"}],
                "settings":{"vwPackage":"evil.app","labelsNever":"","animalMode":true,"animalModeAccepted":true,"carName":5,"batteryLimit":"x","chargerKm":12}}""")), inside)
        assertEquals(mapOf<String, Any>("chargerKm" to 12), c.settings)
        assertEquals(1, c.spots.size); assertEquals("", c.spots[0].photo); assertNull(c.pack)
        assertEquals(emptyList<String>(), dir.walk().filter { it.isFile }.map { it.name }.toList())
        dir.deleteRecursively()
    }

    @Test fun batteryMustStandStill() {
        val new = dk.buzzklima.app.automation.Settled(50)
        assertFalse(new.add(-1, -1, 0)); assertFalse(new.add(50, 150, 100)); assertFalse(new.add(50, 150, 2_000))
        assertFalse(new.add(48, 144, 2_300))                       // the fresh level arrives
        assertTrue(new.add(48, 144, 3_000))
        val same = dk.buzzklima.app.automation.Settled(50)
        assertFalse(same.add(50, 150, 0)); assertTrue(same.add(50, 150, 2_500))
        val noRange = dk.buzzklima.app.automation.Settled(-1)
        assertFalse(noRange.add(50, -1, 0)); assertFalse(noRange.add(50, -1, 1_000)); assertFalse(noRange.add(50, 150, 1_100)); assertTrue(noRange.add(50, 150, 1_800))
    }

    @Test fun searchFollowsTheMap() {
        val tile = 570f                                                          // a phone with density 3: 1080 x 1700 pixels of map
        fun view(lat: Double, lon: Double, zoom: Double) = Camera(Camera.x(lon), Camera.y(lat), zoom).area(1080f, 1700f, tile)
        val v = view(56.0, 10.5, 6.6)
        assertTrue(v.contains(Area(54.8, 8.2, 57.6, 12.6)))                       // all of Denmark is on screen
        val camp = Place.Kind.CAMP
        assertTrue(Places.searched(camp, v).contains(Area(54.8, 8.2, 57.6, 12.6)))  // and is searched
        val town = Places.searched(camp, view(55.44, 11.79, 14.0))
        assertEquals(100.0, Chargers.distanceKm(town.south, 11.79, town.north, 11.79), 0.3)
        assertEquals(520.0, Places.searched(camp, view(60.0, 12.0, 5.0)).let { Chargers.distanceKm(it.south, 12.0, it.north, 12.0) }, 2.0)
        // A finished search always covers its own view, or the map would search forever.
        for (k in Place.Kind.entries + null) for (z in 10..40) for (la in listOf(36.0, 55.4, 70.0)) view(la, 11.8, z / 2.0).let { assertTrue("$k $z $la", Places.searched(k, it).contains(Places.needed(k, it))) }
        // Moving around town needs no new search.
        assertTrue(town.contains(Places.needed(camp, view(55.6, 12.0, 12.0)))); assertFalse(town.contains(Places.needed(camp, view(56.2, 11.8, 12.0))))
        assertTrue(v.contains(v.inner(.7))); assertFalse(v.inner(.7).contains(v))
    }

    @Test fun pinsAreGrouped() {
        fun p(lat: Double, lon: Double) = Place("", lat, lon, 1, Place.Kind.CAMP)
        val l = listOf(p(55.44, 11.79), p(55.45, 11.80), p(56.15, 10.20))
        assertEquals(listOf(2, 1), Cluster.of(l, 7.0, 190.0).map { it.points.size })
        assertEquals(3, Cluster.of(l, 14.0, 190.0).size)
        val many = (0 until 4000).map { p(54.5 + it % 63 * .05, 8.0 + it / 63 * .07) }
        val t = System.nanoTime(); val c = Cluster.of(many, 6.5, 190.0)
        assertEquals(4000, c.sumOf { it.points.size }); assertTrue(c.size < 200); assertTrue((System.nanoTime() - t) / 1e6 < 500)
    }
}
