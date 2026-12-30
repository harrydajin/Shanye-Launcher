package com.example.carlauncher.data

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WeatherPlacesTest {
    private val home = WeatherPoint.of(30.34, 120.16, WeatherSource.CITY, "杭州", "浙江")!!
    private val ip = WeatherPoint.of(31.22, 121.47, WeatherSource.IP, "上海")!!

    @Test fun disabledNeverLooksUpOrUsesSavedCity() = runBlocking {
        assertNull(WeatherPolicy.resolve(WeatherStatus.DISABLED, true, home,
            { error("device") }, { error("ip") }))
    }

    @Test fun deviceThenRecentLocationWinAndNeverContactIp() = runBlocking {
        for (source in listOf(WeatherSource.DEVICE, WeatherSource.RECENT)) {
            val point = WeatherPoint.of(34.0, 112.1, source)!!
            assertEquals(point, WeatherPolicy.resolve(null, true, home, { point }, { error("ip") }))
        }
    }

    @Test fun noSystemFixAndNoIpPermissionStaysLocal() = runBlocking {
        assertNull(WeatherPolicy.resolve(null, false, null, { null }, { error("ip") }))
        assertEquals(home, WeatherPolicy.resolve(null, false, home, { null }, { error("ip") }))
    }

    @Test fun devicePermissionDoesNotGateManualOrConsentedIp() = runBlocking {
        for (gate in listOf(WeatherStatus.PERMISSION, WeatherStatus.LOCATION_OFF)) {
            assertEquals(home, WeatherPolicy.resolve(gate, false, home, { error("device") }, { error("ip") }))
            assertEquals(ip, WeatherPolicy.resolve(gate, true, home, { error("device") }, { ip }))
        }
    }

    @Test fun ipFailureFallsBackToChosenCity() = runBlocking {
        assertEquals(home, WeatherPolicy.resolve(null, true, home, { null }, { null }))
        assertEquals(ip, WeatherPolicy.resolve(null, true, home, { null }, { ip }))
    }

    @Test fun oldAndFutureDatedFixesExpire() {
        assertNull(WeatherPolicy.sourceForAge(-1L))
        assertEquals(WeatherSource.DEVICE, WeatherPolicy.sourceForAge(120_000))
        assertEquals(WeatherSource.RECENT, WeatherPolicy.sourceForAge(120_001))
        assertEquals(WeatherSource.RECENT, WeatherPolicy.sourceForAge(3_600_000))
        assertNull(WeatherPolicy.sourceForAge(3_600_001))
    }

    @Test fun invalidIpResponsesAreNotLocations() {
        val obj = JSONObject().put("success", true).put("latitude", 31.22).put("longitude", 121.47)
        assertNull(WeatherPlaces.parseIp(obj))
        assertEquals(ip, WeatherPlaces.parseIp(obj.put("city", "上海")))
        assertNull(WeatherPlaces.parseIp(obj.put("success", false)))
        assertNull(WeatherPlaces.parseIp(obj.put("success", true).put("latitude", 91)))
        assertNull(WeatherPlaces.parseIp(obj.put("latitude", 0.01).put("longitude", -0.02)))
    }

    @Test fun cityResultsDedupePreserveDistinctRegionsAndRoundBeforeStorage() {
        val city = JSONObject().put("name", "杭州").put("admin1", "浙江")
            .put("latitude", 30.34267).put("longitude", 120.16003)
        val other = JSONObject(city.toString()).put("admin1", "其他")
        val list = org.json.JSONArray().put(city).put(city).put(JSONObject()).put(other)
        val result = WeatherPlaces.parseCities(JSONObject().put("results", list))
        assertEquals(2, result.size)
        assertEquals(home, result.first())
        assertEquals(30.3, result.first().lat, 0.0001)
        assertEquals(120.2, result.first().lon, 0.0001)
        val json = WeatherPlaces.encode(result.first())
        assertFalse(json.contains("30.34267"))
        assertEquals(home, WeatherPlaces.decode(json, WeatherSource.CITY))
        assertNull(WeatherPlaces.decode("broken", WeatherSource.CITY))
    }

    private val index = java.io.File("src/main/assets/weather-cities.tsv")
    private fun local(query: String) = index.useLines { WeatherPlaces.localCities(query, it) }

    @Test fun jinChengResolvesToShanxiNotSichuan() {
        for (term in listOf("晋城", "晋城市", "山西晋城", "山西省 晋城市", "Jin Cheng", "jinchengshi", "晋城，山西")) {
            val result = local(term).single()
            assertEquals("晋城市", result.name)
            assertEquals("中国 · 山西省", result.region)
            assertEquals(35.5, result.lat, 0.0001)
            assertEquals(112.8, result.lon, 0.0001)
        }
        assertTrue(local("四川晋城").isEmpty())
        assertEquals("南充市", local("四川省南充市").single().name)
    }

    @Test fun duplicatePinyinKeepsBothProvincesAndUnknownLocationsCanSearchOnline() {
        assertEquals(setOf("苏州市", "宿州市"), local("suzhou").map { it.name }.toSet())
        assertEquals("苏州市", local("江苏苏州").single().name)
        assertEquals("宿州市", local("安徽省宿州").single().name)
        assertEquals("西安市", local("Xi'an").single().name)
        assertEquals("北京市", local("北京").single().name)
        assertTrue(local("山西省晋城市阳城县").isEmpty())
        assertTrue(local("Berlin").isEmpty())
    }

    @Test fun offlineCityIndexHasValidCoordinatesAndUniqueFullNames() {
        val rows = index.readLines().filterNot { it.startsWith('#') }
        assertTrue(rows.size >= 350)
        for (line in rows) {
            val (region, name, spelling, lat, lon) = line.split('\t')
            assertTrue(region.isNotBlank() && name.isNotBlank() && spelling.isNotBlank())
            assertTrue(lat.toDouble() in 0.0..55.0 && lon.toDouble() in 73.0..136.0)
            assertEquals(name, WeatherPlaces.localCities(name, sequenceOf(line)).single().name)
        }
        assertEquals(rows.size, rows.map { it.substringBeforeLast('\t').split('\t').take(2) }.distinct().size)
    }

    @Test fun oldForecastIsClearlyLabeled() {
        val old = WeatherState(hasData = true, text = "小雨", source = WeatherSource.IP, place = "上海")
        assertEquals("小雨 · 上次天气", old.summary)
        assertEquals("上海 · IP", old.locationLabel)
        assertEquals("小雨", old.copy(ok = true).summary)
    }
}
