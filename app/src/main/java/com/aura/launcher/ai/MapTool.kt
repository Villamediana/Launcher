package com.aura.launcher.ai

import android.content.Context
import android.content.res.Resources
import android.location.Address
import android.location.Geocoder
import android.location.Location
import com.aura.launcher.R
import com.aura.launcher.data.Locator
import com.aura.launcher.web.Geo
import com.aura.launcher.web.Place
import com.aura.launcher.web.Transit
import com.aura.launcher.web.TravelMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * The map, for the assistant itself to look at: which address was meant, where
 * the person is, how far and how long. An address said out loud arrives badly
 * spelled, and any site it is typed into answers "not found"; here it comes back
 * whole, with the ones that look like it.
 *
 * Two maps are asked at once: the phone's own (Google's, on most) and
 * OpenStreetMap's. Either is enough.
 */
class MapTool(
    private val geo: () -> Geo,
    private val transit: Transit = Transit(),
    private val here: suspend (Context) -> Location? = { Locator.currentOrLastKnown(it, FRESH_MS) },
) : AssistTool {

    override val name = "map"

    override val definition: JsonObject = Foundry.function(
        name, "Look at the map: finds an address or a place even when it is badly spelled (full address, position, how far, and the ones that look like it), says where the person is, and how long a way takes.",
        JsonObject(mapOf(
            "find" to text("The address or place, as they said it, with the neighbourhood or city if they gave one. Leave out to get only the address where they are now"),
            "way" to buildJsonObject {
                put("type", "string"); put("description", "Also how far and how long to the first match, going this way")
                put("enum", JsonArray(Way.entries.map { JsonPrimitive(it.name.lowercase()) }))
            },
            "from" to text("Where that way starts, when it is not where they are"),
        )),
        emptyList(),
    )

    private enum class Way(val road: TravelMode?) { CAR(TravelMode.DRIVING), TRANSIT(null), FOOT(TravelMode.WALKING), BIKE(TravelMode.CYCLING) }

    override fun label(args: JsonObject, res: Resources): String = res.getString(R.string.tool_map)

    override suspend fun run(args: JsonObject, host: AssistHost): String {
        val at = here(host.context)
        val out = StringBuilder("ok: ")
        out.append(if (at == null) "where they are is not known (location is off or not allowed)" else "they are at ${addressOf(host.context, at) ?: "an address the map does not name"} (${spot(at.latitude, at.longitude)})")
        val asked = args.s("find") ?: return out.toString()
        val found = find(host.context, asked, at) ?: return "error: the map did not answer; try once more"
        if (found.isEmpty()) return "error: nothing like \"$asked\" on the map; try it written another way, or without the number. " + out.removePrefix("ok: ")
        out.append("\nFor \"").append(asked).append("\":")
        found.forEachIndexed { i, p -> out.append("\n").append(i + 1).append(". ").append(told(p)) }
        val way = args.s("way")?.let { w -> Way.entries.firstOrNull { it.name.equals(w, ignoreCase = true) } } ?: return out.toString()
        val start = args.s("from")?.let { from ->
            find(host.context, from, at)?.firstOrNull()?.also { out.append("\nStarting at: ").append(told(it)) } ?: return "$out\nThe start, \"$from\", is not on the map."
        } ?: at?.let { Place("", "", it.latitude, it.longitude) } ?: return "$out\nNo way there: it is not known where they are."
        return out.append("\n").append(journey(start, found.first(), way)).toString()
    }

    /** Null when no map could be asked. */
    private suspend fun find(context: Context, what: String, near: Location?): List<Place>? = coroutineScope {
        val phones = async { withTimeoutOrNull(PHONE_MAP_MS) { onPhone(context, what, near) }.orEmpty() }
        val open = async { geo().search(what, near?.latitude, near?.longitude) }
        val all = phones.await() + open.await().getOrElse { if (phones.await().isEmpty()) return@coroutineScope null else emptyList() }
        // The same door told by both.
        all.filterIndexed { i, p -> all.take(i).none { Geo.distanceMetres(it.lat, it.lon, p.lat, p.lon) < SAME_M } }.take(MOST)
    }

    /** The phone's own map: round here first, then anywhere. */
    @Suppress("DEPRECATION")
    private suspend fun onPhone(context: Context, what: String, near: Location?): List<Place> = blocking {
        val map = Geocoder(context, Locale.getDefault())
        val close = near?.let { map.getFromLocationName(what, 4, it.latitude - ROUND, it.longitude - ROUND, it.latitude + ROUND, it.longitude + ROUND) }
        (close?.takeIf { it.isNotEmpty() } ?: map.getFromLocationName(what, 4)).orEmpty().mapNotNull { a ->
            val line = line(a) ?: return@mapNotNull null
            Place(line.substringBefore(" - "), line.substringAfter(" - ", ""), a.latitude, a.longitude, near?.let { Geo.distanceMetres(it.latitude, it.longitude, a.latitude, a.longitude) })
        }
    }.orEmpty()

    @Suppress("DEPRECATION")
    private suspend fun addressOf(context: Context, at: Location): String? = withTimeoutOrNull(PHONE_MAP_MS) {
        blocking { Geocoder(context, Locale.getDefault()).getFromLocation(at.latitude, at.longitude, 1)?.firstOrNull()?.let(::line) }
    }

    /** The geocoder blocks and does not hear a cancellation: it is left to finish by itself. */
    private suspend fun <T> blocking(ask: () -> T): T? = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async { runCatching(ask).getOrNull() }.await()

    private fun line(a: Address): String? = a.getAddressLine(0)?.takeIf { it.isNotBlank() }

    private suspend fun journey(from: Place, to: Place, way: Way): String {
        if (way.road != null) return geo().route(from.lat, from.lon, to.lat, to.lon, way.road).fold(
            { "${way.name.lowercase()} to 1: ${it.distanceText}, ${minutes(it.durationS.toInt())}" + if (way == Way.CAR) " with no traffic" else "" },
            { "No ${way.name.lowercase()} way to 1 (${it.message})" },
        )
        val trip = transit.plan(from.lat, from.lon, to.lat, to.lon).getOrNull()?.minByOrNull { it.endMs } ?: return "No public transport found to 1"
        val zone = java.time.ZoneId.systemDefault()
        fun hour(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().withSecond(0).withNano(0)
        return "transit to 1: ${minutes(trip.durationS)}, leaving ${hour(trip.startMs)}, there at ${hour(trip.endMs)}: " + trip.legs.joinToString(", then ") { l ->
            if (l.isWalk) "walk ${minutes(l.durationS)}" else "${l.mode.lowercase()} ${l.line}" + (if (l.headsign.isNotBlank()) " to ${l.headsign}" else "") + " from ${l.fromName}, ${minutes(l.durationS)}"
        }
    }

    companion object {
        private const val FRESH_MS = 5 * 60_000L
        private const val PHONE_MAP_MS = 4_000L
        /** Degrees each way: a big city and what is round it. */
        private const val ROUND = 0.5
        private const val SAME_M = 40.0
        private const val MOST = 7

        private fun text(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
        private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        private fun spot(lat: Double, lon: Double) = String.format(Locale.US, "%.5f, %.5f", lat, lon)
        private fun told(p: Place) = listOfNotNull(p.name, p.detail.ifBlank { null }).joinToString(" — ") + " (" + listOfNotNull(p.distanceText?.let { "$it away" }, spot(p.lat, p.lon)).joinToString("; ") + ")"
        private fun minutes(s: Int) = (s / 60).coerceAtLeast(1).let { if (it < 60) "$it min" else "${it / 60} h ${it % 60} min" }
    }
}
