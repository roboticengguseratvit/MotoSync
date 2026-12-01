package com.example.motosync

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import kotlin.math.*

data class LatLon(val lat: Double, val lon: Double)
data class Place(val name: String, val point: LatLon)

data class RouteStep(
    val direction: Int,       // Protocol.DIR_* for the manoeuvre at the START of this step
    val road: String,         // road you are on after the manoeuvre
    val distanceM: Double,
    val durationS: Double,
    val start: LatLon,        // where the manoeuvre happens
    val path: List<LatLon>
)

data class Route(
    val steps: List<RouteStep>,
    val distanceM: Double,
    val durationS: Double,
    val source: String = "OSRM"     // which service made this route
)

data class NavState(
    val direction: Int,
    val distanceToTurnM: Int,
    val road: String,
    val etaMin: Int,
    val remainingM: Int,
    val arrived: Boolean,
    val offRoute: Boolean
)

// ---------------- Internet helpers ----------------

private fun httpGet(url: String): String {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.setRequestProperty("User-Agent", "MotoSyncStudentProject/1.0 (Android student project)")
    conn.setRequestProperty("Accept-Language", "en")
    conn.connectTimeout = 10000
    conn.readTimeout = 15000
    try {
        if (conn.responseCode != 200) throw Exception("server replied ${conn.responseCode}")
        return conn.inputStream.bufferedReader().use { it.readText() }
    } catch (e: UnknownHostException) {
        throw Exception("no internet connection")
    } catch (e: SocketTimeoutException) {
        throw Exception("server too slow, try again")
    } finally {
        conn.disconnect()
    }
}

private fun httpPost(url: String, body: String, headers: Map<String, String>): String {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.requestMethod = "POST"
    conn.doOutput = true
    conn.setRequestProperty("Content-Type", "application/json")
    headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
    conn.connectTimeout = 10000
    conn.readTimeout = 15000
    try {
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        if (code != 200) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            val msg = runCatching {
                JSONObject(err).getJSONObject("error").getString("message")
            }.getOrDefault("server replied $code")
            throw Exception(msg.take(160))
        }
        return conn.inputStream.bufferedReader().use { it.readText() }
    } catch (e: UnknownHostException) {
        throw Exception("no internet connection")
    } catch (e: SocketTimeoutException) {
        throw Exception("server too slow, try again")
    } finally {
        conn.disconnect()
    }
}

// ---------------- Destination search (two free servers) ----------------

object Geo {
    fun search(query: String): List<Place> {
        val errors = mutableListOf<String>()

        try {
            val r = nominatim(query)
            if (r.isNotEmpty()) return r
        } catch (e: Exception) {
            errors.add("Nominatim: ${e.message}")
        }

        try {
            val r = photon(query)
            if (r.isNotEmpty()) return r
        } catch (e: Exception) {
            errors.add("Photon: ${e.message}")
        }

        if (errors.size >= 2) throw Exception(errors.joinToString(" | "))
        return emptyList()
    }

    private fun nominatim(query: String): List<Place> {
        val q = URLEncoder.encode(query, "UTF-8")
        val arr = JSONArray(httpGet("https://nominatim.openstreetmap.org/search?q=$q&format=json&limit=5"))
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Place(
                o.getString("display_name"),
                LatLon(o.getString("lat").toDouble(), o.getString("lon").toDouble())
            )
        }
    }

    private fun photon(query: String): List<Place> {
        val q = URLEncoder.encode(query, "UTF-8")
        val root = JSONObject(httpGet("https://photon.komoot.io/api/?q=$q&limit=5&lang=en"))
        val feats = root.getJSONArray("features")
        return (0 until feats.length()).map {
            val f = feats.getJSONObject(it)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            val name = listOf("name", "street", "district", "city", "state")
                .mapNotNull { key -> p.optString(key, "").ifBlank { null } }
                .distinct()
                .joinToString(", ")
            Place(name.ifBlank { "Unnamed place" }, LatLon(c.getDouble(1), c.getDouble(0)))
        }
    }
}

// ---------------- Route steps: Google Routes API ----------------

object GoogleRoutes {
    private const val ENDPOINT = "https://routes.googleapis.com/directions/v2:computeRoutes"

    // Only ask for the fields we use (Google requires a field mask)
    private const val FIELDS =
        "routes.legs.steps.distanceMeters," +
                "routes.legs.steps.staticDuration," +
                "routes.legs.steps.startLocation," +
                "routes.legs.steps.endLocation," +
                "routes.legs.steps.polyline.encodedPolyline," +
                "routes.legs.steps.navigationInstruction"

    fun route(from: LatLon, to: LatLon, key: String): Route {
        return try {
            request(from, to, key, "TWO_WHEELER").copy(source = "Google, two-wheeler")
        } catch (e: Exception) {
            request(from, to, key, "DRIVE").copy(source = "Google, driving")
        }
    }

    private fun waypoint(p: LatLon): JSONObject =
        JSONObject().put(
            "location",
            JSONObject().put(
                "latLng",
                JSONObject().put("latitude", p.lat).put("longitude", p.lon)
            )
        )

    private fun request(from: LatLon, to: LatLon, key: String, mode: String): Route {
        val body = JSONObject()
            .put("origin", waypoint(from))
            .put("destination", waypoint(to))
            .put("travelMode", mode)
            .put("languageCode", "en-US")
            .put("units", "METRIC")
            .toString()

        val text = httpPost(
            ENDPOINT, body,
            mapOf("X-Goog-Api-Key" to key, "X-Goog-FieldMask" to FIELDS)
        )

        val routes = JSONObject(text).optJSONArray("routes")
        if (routes == null || routes.length() == 0) throw Exception("no route found")
        val legs = routes.getJSONObject(0).getJSONArray("legs")

        val steps = mutableListOf<RouteStep>()
        for (l in 0 until legs.length()) {
            val arr = legs.getJSONObject(l).optJSONArray("steps") ?: continue
            for (i in 0 until arr.length()) steps.add(parseStep(arr.getJSONObject(i)))
        }
        if (steps.isEmpty()) throw Exception("route has no steps")

        // Google has no "arrive" step, so we add one at the end
        val last = steps.last()
        val endPoint = last.path.last()
        steps.add(RouteStep(Protocol.DIR_ARRIVED, last.road, 0.0, 0.0, endPoint, listOf(endPoint)))

        return Route(steps, steps.sumOf { it.distanceM }, steps.sumOf { it.durationS })
    }

    private fun parseStep(s: JSONObject): RouteStep {
        val start = latLng(s.getJSONObject("startLocation"))
        val end = latLng(s.getJSONObject("endLocation"))
        val encoded = s.optJSONObject("polyline")?.optString("encodedPolyline", "") ?: ""
        val path = if (encoded.isNotEmpty()) decodePolyline(encoded) else listOf(start, end)
        val nav = s.optJSONObject("navigationInstruction")
        val maneuver = nav?.optString("maneuver", "") ?: ""
        val text = nav?.optString("instructions", "") ?: ""
        return RouteStep(
            direction = directionFor(maneuver),
            road = roadFrom(text),
            distanceM = s.optDouble("distanceMeters", 0.0),
            durationS = s.optString("staticDuration", "0s").removeSuffix("s").toDoubleOrNull() ?: 0.0,
            start = start,
            path = path
        )
    }

    private fun latLng(o: JSONObject): LatLon {
        val l = o.getJSONObject("latLng")
        return LatLon(l.getDouble("latitude"), l.getDouble("longitude"))
    }

    // TURN_LEFT, TURN_SLIGHT_LEFT, UTURN_RIGHT, ROUNDABOUT_LEFT ... to our direction codes
    private fun directionFor(maneuver: String): Int = when {
        maneuver.startsWith("UTURN") -> Protocol.DIR_UTURN
        maneuver.contains("LEFT") -> Protocol.DIR_LEFT
        maneuver.contains("RIGHT") -> Protocol.DIR_RIGHT
        else -> Protocol.DIR_STRAIGHT
    }

    // "Turn left onto MG Road" -> "MG Road"
    private fun roadFrom(instructions: String): String {
        val line = instructions.lineSequence().firstOrNull()?.trim() ?: return ""
        for (marker in listOf(" onto ", " toward ", " towards ", " on ")) {
            val i = line.lastIndexOf(marker)
            if (i >= 0) return line.substring(i + marker.length).trim()
        }
        return line
    }

    // Standard Google encoded polyline
    private fun decodePolyline(encoded: String): List<LatLon> {
        val out = mutableListOf<LatLon>()
        var index = 0
        var lat = 0
        var lng = 0
        while (index < encoded.length) {
            var result = 0
            var shift = 0
            var b: Int
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            lat += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)

            result = 0
            shift = 0
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            lng += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)

            out.add(LatLon(lat / 1e5, lng / 1e5))
        }
        return out
    }
}

// ---------------- Route steps: OSRM (free backup) ----------------

object Osrm {
    fun route(from: LatLon, to: LatLon): Route {
        val url = "https://router.project-osrm.org/route/v1/driving/" +
                "${from.lon},${from.lat};${to.lon},${to.lat}" +
                "?steps=true&geometries=geojson&overview=false"
        val root = JSONObject(httpGet(url))
        if (root.getString("code") != "Ok") throw Exception("no route found (${root.getString("code")})")
        val r = root.getJSONArray("routes").getJSONObject(0)
        val stepsJson = r.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
        val steps = (0 until stepsJson.length()).map { parseStep(stepsJson.getJSONObject(it)) }
        return Route(steps, r.getDouble("distance"), r.getDouble("duration"), "OSRM")
    }

    private fun parseStep(s: JSONObject): RouteStep {
        val m = s.getJSONObject("maneuver")
        val loc = m.getJSONArray("location")
        val coords = s.getJSONObject("geometry").getJSONArray("coordinates")
        val path = (0 until coords.length()).map {
            val c = coords.getJSONArray(it)
            LatLon(c.getDouble(1), c.getDouble(0))
        }
        return RouteStep(
            direction = directionFor(m.getString("type"), m.optString("modifier", "")),
            road = s.optString("name", ""),
            distanceM = s.getDouble("distance"),
            durationS = s.getDouble("duration"),
            start = LatLon(loc.getDouble(1), loc.getDouble(0)),
            path = path
        )
    }

    private fun directionFor(type: String, modifier: String): Int = when {
        type == "arrive" -> Protocol.DIR_ARRIVED
        modifier.contains("uturn") -> Protocol.DIR_UTURN
        modifier.contains("left") -> Protocol.DIR_LEFT
        modifier.contains("right") -> Protocol.DIR_RIGHT
        else -> Protocol.DIR_STRAIGHT
    }
}

// ---------------- Picks Google if a key is set, otherwise OSRM ----------------

object Routing {
    fun route(from: LatLon, to: LatLon): Route {
        val key = Secrets.ROUTES_API_KEY
        if (key.isBlank() || key.startsWith("PASTE")) {
            return Osrm.route(from, to).copy(source = "OSRM, no Google key set")
        }
        return try {
            GoogleRoutes.route(from, to, key)
        } catch (e: Exception) {
            Osrm.route(from, to).copy(source = "OSRM, Google failed: ${e.message}")
        }
    }
}

// ---------------- Built-in test route (works with no internet) ----------------
// East, left turn north, right turn east, then arrive. About 1.1 km.

fun demoRoute(): Route {
    val a = LatLon(12.9716, 77.5946)
    val b = LatLon(12.9716, 77.5983)
    val c = LatLon(12.9743, 77.5983)
    val d = LatLon(12.9743, 77.6020)

    fun step(dir: Int, road: String, from: LatLon, to: LatLon): RouteStep {
        val dist = haversine(from, to)
        return RouteStep(dir, road, dist, dist / 8.0, from, listOf(from, to))
    }

    val steps = listOf(
        step(Protocol.DIR_STRAIGHT, "Start Road", a, b),
        step(Protocol.DIR_LEFT, "MG Road", b, c),
        step(Protocol.DIR_RIGHT, "Church Street", c, d),
        RouteStep(Protocol.DIR_ARRIVED, "Church Street", 0.0, 0.0, d, listOf(d))
    )
    return Route(steps, steps.sumOf { it.distanceM }, steps.sumOf { it.durationS }, "Offline test")
}

// ---------------- Distance maths ----------------

fun haversine(a: LatLon, b: LatLon): Double {
    val r = 6371000.0
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * r * asin(sqrt(h))
}

private fun distToSegment(p: LatLon, a: LatLon, b: LatLon): Double {
    val kx = 111320.0 * cos(Math.toRadians(p.lat))
    val ky = 110540.0
    val ax = (a.lon - p.lon) * kx
    val ay = (a.lat - p.lat) * ky
    val ex = (b.lon - p.lon) * kx
    val ey = (b.lat - p.lat) * ky
    val dx = ex - ax
    val dy = ey - ay
    val len2 = dx * dx + dy * dy
    val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
    return hypot(ax + t * dx, ay + t * dy)
}

private fun distToPath(p: LatLon, path: List<LatLon>): Double {
    if (path.isEmpty()) return Double.MAX_VALUE
    if (path.size == 1) return haversine(p, path[0])
    var best = Double.MAX_VALUE
    for (i in 0 until path.size - 1) best = min(best, distToSegment(p, path[i], path[i + 1]))
    return best
}

// ---------------- Follows the rider along the route ----------------

class RouteTracker(private val route: Route) {
    private var idx = 0
    private var offCount = 0

    fun update(pos: LatLon): NavState {
        val steps = route.steps

        // Move on to the next step(s) when we reach their manoeuvre point
        while (idx + 1 < steps.size && haversine(pos, steps[idx + 1].start) < 35.0) idx++

        if (idx >= steps.size - 1) {
            return NavState(Protocol.DIR_ARRIVED, 0, steps.last().road, 0, 0, true, false)
        }

        val toNext = haversine(pos, steps[idx + 1].start)

        // Find the next real turn (skip "continue straight" steps)
        var k = idx + 1
        var distToTurn = toNext
        while (k < steps.size - 1 && steps[k].direction == Protocol.DIR_STRAIGHT) {
            distToTurn += steps[k].distanceM
            k++
        }

        // Whole trip remaining
        var remainingM = toNext
        var remainingS = if (steps[idx].distanceM > 0)
            (toNext / steps[idx].distanceM).coerceIn(0.0, 1.0) * steps[idx].durationS else 0.0
        for (j in idx + 1 until steps.size) {
            remainingM += steps[j].distanceM
            remainingS += steps[j].durationS
        }

        // Off route if far from this step and the next one, several fixes in a row
        val dCur = distToPath(pos, steps[idx].path)
        val dNext = distToPath(pos, steps[idx + 1].path)
        offCount = if (min(dCur, dNext) > 60.0) offCount + 1 else 0

        return NavState(
            direction = steps[k].direction,
            distanceToTurnM = distToTurn.roundToInt(),
            road = steps[k].road,
            etaMin = ceil(remainingS / 60.0).toInt(),
            remainingM = remainingM.roundToInt(),
            arrived = false,
            offRoute = offCount >= 3
        )
    }
}

// Points along the route every 10 m, used by "Simulate drive"
fun resample(route: Route, spacingM: Double = 10.0): List<LatLon> {
    val pts = route.steps.flatMap { it.path }
    if (pts.isEmpty()) return emptyList()
    val out = mutableListOf(pts[0])
    var carry = 0.0
    for (i in 0 until pts.size - 1) {
        val a = pts[i]
        val b = pts[i + 1]
        val seg = haversine(a, b)
        if (seg == 0.0) continue
        var d = spacingM - carry
        while (d <= seg) {
            val t = d / seg
            out.add(LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t))
            d += spacingM
        }
        carry = seg - (d - spacingM)
    }
    out.add(pts.last())
    return out
}

// ---------------- Phone GPS ----------------

class GpsSource(private val context: Context) {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var listener: LocationListener? = null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun lastKnown(): LatLon? {
        if (!hasPermission()) return null
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        return loc?.let { LatLon(it.latitude, it.longitude) }
    }

    @SuppressLint("MissingPermission")
    fun start(onFix: (LatLon) -> Unit) {
        if (!hasPermission() || listener != null) return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                onFix(LatLon(location.latitude, location.longitude))
            }
        }
        listener = l
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (lm.isProviderEnabled(p)) {
                lm.requestLocationUpdates(p, 1000L, 0f, l, Looper.getMainLooper())
            }
        }
    }

    fun stop() {
        listener?.let { lm.removeUpdates(it) }
        listener = null
    }
}