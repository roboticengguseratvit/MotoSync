package com.example.motosync

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timeline
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

// ---------------- The finished ride ----------------

data class RideSummary(
    val source: String,          // "Live", "Simulated" or "Live, no route"
    val startedAtMs: Long,
    val elapsedMs: Long,
    val movingMs: Long,
    val distanceM: Double,
    val avgSpeedKmh: Double,     // distance / moving time
    val maxSpeedKmh: Double,
    val track: List<LatLon>
)

// ---------------- Records a ride while it happens ----------------

class RideRecorder {
    var active by mutableStateOf(false)
        private set
    var source by mutableStateOf("")
        private set
    var distanceM by mutableStateOf(0.0)
        private set
    var currentSpeedKmh by mutableStateOf(0.0)
        private set
    var maxSpeedKmh by mutableStateOf(0.0)
        private set
    var startedAtMs = 0L
        private set

    private var movingMs = 0L
    private var anchor: LatLon? = null
    private var anchorTime = 0L
    private val _track = mutableStateListOf<LatLon>()
    val track: List<LatLon> get() = _track
    private val recent = ArrayDeque<Pair<Long, Double>>()   // time, distance so far

    fun start(sourceName: String) {
        source = sourceName
        active = true
        distanceM = 0.0
        currentSpeedKmh = 0.0
        maxSpeedKmh = 0.0
        startedAtMs = System.currentTimeMillis()
        movingMs = 0L
        anchor = null
        anchorTime = 0L
        _track.clear()
        recent.clear()
    }

    // accuracyM is the GPS accuracy in metres (simulated rides use a small value)
    fun add(pos: LatLon, accuracyM: Float, timeMs: Long = System.currentTimeMillis()) {
        if (!active) return

        val a = anchor
        if (a == null) {
            anchor = pos
            anchorTime = timeMs
            _track.add(pos)
            recent.addLast(timeMs to 0.0)
            return
        }

        val d = haversine(a, pos)
        val dtMs = timeMs - anchorTime
        if (dtMs <= 0L) return

        val v = d / (dtMs / 1000.0)        // metres per second
        if (v <= 70.0) {
            if (_track.isEmpty() || haversine(_track.last(), pos) > 1.0) {
                _track.add(pos)
            }
        }

        // Movement smaller than the GPS noise: keep the old anchor and let the distance build up
        val noiseM = max(3.0, accuracyM * 0.5)
        if (d < noiseM) {
            if (dtMs > 5000L) currentSpeedKmh = 0.0
            return
        }

        if (v > 70.0) return               // a GPS jump, ignore it

        distanceM += d
        movingMs += if (v >= 0.5) dtMs else min(dtMs, 5000L)
        anchor = pos
        anchorTime = timeMs

        // Speed over the last few seconds, so one noisy fix does not spike the top speed
        recent.addLast(timeMs to distanceM)
        while (recent.size > 2 && timeMs - recent.first().first > 12000L) recent.removeFirst()
        val ref = recent.lastOrNull { timeMs - it.first >= 3000L }
        if (ref != null) {
            val kmh = (distanceM - ref.second) / ((timeMs - ref.first) / 1000.0) * 3.6
            currentSpeedKmh = kmh
            if (kmh > maxSpeedKmh) maxSpeedKmh = kmh
        }
    }

    // Ends the ride and returns the summary (null if no ride was running)
    fun finish(): RideSummary? {
        if (!active) return null
        active = false
        currentSpeedKmh = 0.0
        val avg = if (movingMs > 0L) distanceM / (movingMs / 1000.0) * 3.6 else 0.0
        return RideSummary(
            source = source,
            startedAtMs = startedAtMs,
            elapsedMs = System.currentTimeMillis() - startedAtMs,
            movingMs = movingMs,
            distanceM = distanceM,
            avgSpeedKmh = avg,
            maxSpeedKmh = maxSpeedKmh,
            track = track.toList()
        )
    }
}

// ---------------- Formatting ----------------

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatKm(meters: Double): String = "%.2f km".format(meters / 1000.0)

fun formatClock(ms: Long): String =
    SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

// ---------------- Screens ----------------

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 12.sp)
    }
}

// Shown while a ride is being recorded
@Composable
fun RecordingCard(recorder: RideRecorder) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recorder.active) {
        while (recorder.active) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "● RECORDING RIDE (${recorder.source})",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat(formatKm(recorder.distanceM), "Distance")
                Stat(formatDuration(now - recorder.startedAtMs), "Time")
                Stat("%.0f km/h".format(recorder.currentSpeedKmh), "Speed")
                Stat("%.0f km/h".format(recorder.maxSpeedKmh), "Top")
            }
            if (recorder.track.size >= 2) {
                Spacer(Modifier.height(4.dp))
                Text("Live Path Tracker (No Map)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                RouteShape(
                    track = recorder.track,
                    modifier = Modifier.fillMaxWidth().height(160.dp)
                )
            }
        }
    }
}

// Draws the route as a simple line picture (no map, no place names)
@Composable
fun RouteShape(track: List<LatLon>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.primary
    Canvas(modifier = modifier) {
        if (track.size < 2) return@Canvas

        val step = track.size / 800 + 1
        val pts = if (step > 1) track.filterIndexed { i, _ -> i % step == 0 } + track.last() else track

        val minLat = pts.minOf { it.lat }
        val maxLat = pts.maxOf { it.lat }
        val minLon = pts.minOf { it.lon }
        val maxLon = pts.maxOf { it.lon }
        val cosLat = cos(Math.toRadians((minLat + maxLat) / 2))
        val w = max((maxLon - minLon) * cosLat, 1e-7)
        val h = max(maxLat - minLat, 1e-7)
        val pad = 16f
        val scale = min((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val offX = (size.width - (w * scale).toFloat()) / 2f
        val offY = (size.height - (h * scale).toFloat()) / 2f

        fun px(p: LatLon) = Offset(
            offX + ((p.lon - minLon) * cosLat * scale).toFloat(),
            size.height - offY - ((p.lat - minLat) * scale).toFloat()
        )

        val path = Path()
        pts.forEachIndexed { i, p ->
            val o = px(p)
            if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
        }
        drawPath(
            path,
            color = lineColor,
            style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawCircle(Color(0xFF2E7D32), radius = 10f, center = px(pts.first()))
        drawCircle(Color(0xFFC62828), radius = 10f, center = px(pts.last()))
    }
}

// The summary shown when a ride is over
@Composable
fun RideSummaryCard(ride: RideSummary, previous: RideSummary?, onDismiss: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Ride summary", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${ride.source}  •  ${formatClock(ride.startedAtMs)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat(formatKm(ride.distanceM), "Distance")
                Stat(formatDuration(ride.elapsedMs), "Total Time")
                Stat(formatDuration(ride.movingMs), "Moving Time")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("%.1f km/h".format(ride.avgSpeedKmh), "Avg Speed")
                Stat("%.1f km/h".format(ride.maxSpeedKmh), "Top Speed")
                Stat("${(ride.distanceM / 1000.0 * 35).toInt()} kcal", "Est. Energy")
            }

            if (previous != null) {
                val diff = ride.avgSpeedKmh - previous.avgSpeedKmh
                val word = if (diff >= 0) "faster" else "slower"
                Text(
                    "Average speed is %.1f km/h %s than your previous ride (%s)."
                        .format(abs(diff), word, previous.source),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            RouteShape(
                track = ride.track,
                modifier = Modifier.fillMaxWidth().height(160.dp)
            )
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("Close summary") }
        }
    }
}

// This session's rides, newest first
@Composable
fun RideHistoryCard(rides: List<RideSummary>, onSelectRide: (RideSummary) -> Unit, onClearHistory: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Timeline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Recent Rides (${rides.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                if (rides.isNotEmpty()) {
                    ResetButton(
                        label = "Reset history",
                        message = "This deletes all saved rides. It can't be undone.",
                        enabled = true,
                        onConfirm = onClearHistory
                    )
                }
            }
            if (rides.isEmpty()) {
                Text(
                    "No rides recorded yet. Start tracking or start a route to record one!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                rides.asReversed().take(5).forEachIndexed { i, r ->
                    val number = rides.size - i
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectRide(r) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Ride #$number (${r.source})", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(formatClock(r.startedAtMs), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("📏 ${formatKm(r.distanceM)}", fontSize = 13.sp)
                                Text("⏱ ${formatDuration(r.elapsedMs)}", fontSize = 13.sp)
                                Text("⚡ %.1f km/h".format(r.avgSpeedKmh), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

// ---------------- Ride persistence ----------------

fun saveRides(context: Context, rides: List<RideSummary>) {
    val arr = JSONArray()
    rides.forEach { r ->
        val obj = JSONObject()
            .put("source", r.source)
            .put("startedAtMs", r.startedAtMs)
            .put("elapsedMs", r.elapsedMs)
            .put("movingMs", r.movingMs)
            .put("distanceM", r.distanceM)
            .put("avgSpeedKmh", r.avgSpeedKmh)
            .put("maxSpeedKmh", r.maxSpeedKmh)

        val trackArr = JSONArray()
        r.track.forEach { p ->
            trackArr.put(JSONObject().put("lat", p.lat).put("lon", p.lon))
        }
        obj.put("track", trackArr)
        arr.put(obj)
    }
    val prefs = context.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE)
    prefs.edit().putString("saved_rides", arr.toString()).apply()
}

fun loadRides(context: Context): List<RideSummary> {
    val prefs = context.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE)
    val json = prefs.getString("saved_rides", null) ?: return emptyList()
    return runCatching {
        val arr = JSONArray(json)
        val list = mutableListOf<RideSummary>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val trackArr = obj.getJSONArray("track")
            val track = mutableListOf<LatLon>()
            for (j in 0 until trackArr.length()) {
                val pt = trackArr.getJSONObject(j)
                track.add(LatLon(pt.getDouble("lat"), pt.getDouble("lon")))
            }
            list.add(
                RideSummary(
                    source = obj.optString("source", "Live"),
                    startedAtMs = obj.optLong("startedAtMs", 0L),
                    elapsedMs = obj.optLong("elapsedMs", 0L),
                    movingMs = obj.optLong("movingMs", 0L),
                    distanceM = obj.optDouble("distanceM", 0.0),
                    avgSpeedKmh = obj.optDouble("avgSpeedKmh", 0.0),
                    maxSpeedKmh = obj.optDouble("maxSpeedKmh", 0.0),
                    track = track
                )
            )
        }
        list
    }.getOrDefault(emptyList())
}