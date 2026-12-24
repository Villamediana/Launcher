package com.aura.launcher.ai

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import androidx.test.core.app.ApplicationProvider
import com.aura.launcher.AuraApp
import com.aura.launcher.web.Geo
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [MapToolTest.PhoneMap::class])
class MapToolTest {

    private val server = MockWebServer().apply { start() }
    private val app: AuraApp get() = ApplicationProvider.getApplicationContext()
    private val host = object : AssistHost { override val context: Context get() = app; override fun close() = Unit }
    private var at: Location? = Location("test").apply { latitude = -23.589; longitude = -46.634 }

    @After fun stop() { server.shutdown(); PhoneMap.knows = emptyList() }

    private fun ask(vararg args: Pair<String, String>): String = runBlocking {
        MapTool({ Geo(server.url("").toString().trimEnd('/')) }, here = { at }).run(JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }), host)
    }

    private fun door(line: String, lat: Double, lon: Double) = Address(Locale("pt", "BR")).apply { setAddressLine(0, line); latitude = lat; longitude = lon }

    /** The answer of the real service to "rua domingo de morais 2564", with a second one after it. */
    private val station = """{"type":"Feature","properties":{"osm_key":"railway","osm_value":"station","housenumber":"2564","name":"Santa Cruz","street":"Rua Domingos de Morais","district":"Vila Mariana","city":"São Paulo","state":"São Paulo"},"geometry":{"type":"Point","coordinates":[-46.6370296,-23.5979585]}}"""
    private val house = """{"type":"Feature","properties":{"osm_key":"building","osm_value":"house","housenumber":"900","street":"Rua Oscar Freire","district":"Jardim Paulista","city":"São Paulo","state":"São Paulo"},"geometry":{"type":"Point","coordinates":[-46.6689877,-23.5630083]}}"""
    private fun found(vararg f: String) = MockResponse().setBody("""{"type":"FeatureCollection","features":[${f.joinToString(",")}]}""")

    @Test fun aBadlySpelledAddressComesBackWhole() {
        server.enqueue(found(station, house))
        val said = ask("find" to "rua domingo de morais 2564")
        assertTrue(said, said.startsWith("ok: they are at an address the map does not name (-23.58900, -46.63400)"))
        assertTrue(said, "1. Santa Cruz — Rua Domingos de Morais, 2564, Vila Mariana, São Paulo (1.0 km away; -23.59796, -46.63703)" in said)
        assertTrue(said, "2. Rua Oscar Freire, 900 — Jardim Paulista, São Paulo (" in said)
        // The neighbourhood goes out, not the door.
        assertTrue(server.takeRequest().path!!.endsWith("&lat=-23.59&lon=-46.63"))
    }

    @Test fun thePhonesOwnMapComesFirstAndTheSameDoorIsToldOnce() {
        PhoneMap.knows = listOf(door("Rua Oscar Freire, 900 - Jardins, São Paulo - SP", -23.56301, -46.66899))
        server.enqueue(found(house, station))
        val said = ask("find" to "oscar freyre 900")
        assertTrue(said, "they are at Rua Oscar Freire, 900 - Jardins, São Paulo - SP (" in said)
        assertTrue(said, "1. Rua Oscar Freire, 900 — Jardins, São Paulo - SP (" in said)
        assertTrue(said, "2. Santa Cruz" in said)
        assertFalse(said, "\n3." in said)
    }

    @Test fun nothingFoundIsNotTheSameAsNoMap() {
        server.enqueue(found())
        assertTrue(ask("find" to "xyz").startsWith("error: nothing like \"xyz\" on the map; try it written another way"))
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals("error: the map did not answer; try once more", ask("find" to "xyz"))
        at = null
        assertEquals("ok: where they are is not known (location is off or not allowed)", ask())
    }

    @Implements(Geocoder::class)
    class PhoneMap {
        @Implementation fun getFromLocationName(what: String, most: Int): List<Address> = knows
        @Implementation fun getFromLocationName(what: String, most: Int, a: Double, b: Double, c: Double, d: Double): List<Address> = knows
        @Implementation fun getFromLocation(lat: Double, lon: Double, most: Int): List<Address> = knows
        companion object { var knows = emptyList<Address>() }
    }
}
