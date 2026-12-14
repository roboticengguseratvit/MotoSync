package com.example.motosync

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import motosync.security.AtomicRideFile
import motosync.security.RideHistory
import motosync.security.RideHistoryResult
import motosync.security.RideHistoryStorage
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ---------------- One saved ride: the stats AND its map (the GPS track) ----------------

data class SavedRide(
    val id: Long,                // the start time, so every ride has its own id
    val source: String,          // "Live", "Simulated", ...
    val startedAtMs: Long,
    val elapsedMs: Long,
    val movingMs: Long,
    val distanceM: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val track: List<LatLon>      // the route you rode, used to redraw the map
)

// ---------------- Saves rides in a private file on the phone ----------------

class RideStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = AtomicRideFile(File(appContext.filesDir, "rides.json").toPath())
    private val preferences = appContext.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE)
    private val history = RideHistory(object : RideHistoryStorage<SavedRide> {
        override fun read(): List<SavedRide> {
            val source = file.read() ?: return emptyList()
            return try {
                val array = JSONArray(source)
                (0 until array.length()).map { fromJson(array.getJSONObject(it)) }
            } catch (error: JSONException) {
                throw IOException("Unreadable local ride history", error)
            }
        }

        override fun purgeLegacyCopies() {
            file.purgeTemporary()
            // Even after a failed commit, retry so the on-disk value is removed.
            if (!preferences.edit().remove("saved_rides").commit()) {
                throw IOException("Could not remove legacy history")
            }
        }

        override fun replace(rides: List<SavedRide>) {
            val json = try {
                JSONArray().apply { rides.forEach { put(toJson(it)) } }.toString()
            } catch (error: JSONException) {
                throw IOException("Could not encode local ride history", error)
            }
            file.replace(json)
        }
    }, MAX_RIDES, SavedRide::id)

    private val savedRides = mutableStateListOf<SavedRide>()
    val rides: List<SavedRide> get() = savedRides
    var storageFailed by mutableStateOf(false)
        private set

    // Stable oldest-first view used by the summary and the existing group-ride effect.
    val summaries: List<RideSummary> = object : AbstractList<RideSummary>() {
        override val size: Int get() = savedRides.size
        override fun get(index: Int): RideSummary =
            savedRides[savedRides.lastIndex - index].toSummary()
    }

    init {
        publish(history.initialize())
    }

    fun add(ride: SavedRide): Boolean = publish(history.add(ride))
    fun delete(id: Long): Boolean = publish(history.delete(id))
    fun clear(): Boolean = publish(history.clear())

    private fun publish(result: RideHistoryResult): Boolean {
        storageFailed = result != RideHistoryResult.Applied
        val stored = history.rides
        if (savedRides != stored) {
            savedRides.clear()
            savedRides.addAll(stored)
        }
        return !storageFailed
    }

    private fun finite(x: Double) = if (x.isFinite()) x else 0.0

    private fun toJson(r: SavedRide): JSONObject = JSONObject()
        .put("id", r.id)
        .put("source", r.source)
        .put("startedAtMs", r.startedAtMs)
        .put("elapsedMs", r.elapsedMs)
        .put("movingMs", r.movingMs)
        .put("distanceM", finite(r.distanceM))
        .put("avgSpeedKmh", finite(r.avgSpeedKmh))
        .put("maxSpeedKmh", finite(r.maxSpeedKmh))
        .put("track", encodeTrack(thin(r.track)))

    private fun fromJson(o: JSONObject): SavedRide = SavedRide(
        id = o.getLong("id"),
        source = o.optString("source", "Ride"),
        startedAtMs = o.getLong("startedAtMs"),
        elapsedMs = o.optLong("elapsedMs"),
        movingMs = o.optLong("movingMs"),
        distanceM = o.optDouble("distanceM", 0.0),
        avgSpeedKmh = o.optDouble("avgSpeedKmh", 0.0),
        maxSpeedKmh = o.optDouble("maxSpeedKmh", 0.0),
        track = decodeTrack(o.optString("track", ""))
    )

    // Keeps the file small on very long rides
    private fun thin(track: List<LatLon>): List<LatLon> {
        if (track.size <= 1500) return track
        val step = track.size / 1500 + 1
        return track.filterIndexed { i, _ -> i % step == 0 } + track.last()
    }

    companion object {
        const val MAX_RIDES = 200
    }
}

// ---------------- The track as a short text (Google's polyline format) ----------------

fun encodeTrack(points: List<LatLon>): String {
    val sb = StringBuilder()
    var prevLat = 0
    var prevLon = 0
    for (p in points) {
        val lat = (p.lat * 1e5).roundToInt()
        val lon = (p.lon * 1e5).roundToInt()
        encodeValue(lat - prevLat, sb)
        encodeValue(lon - prevLon, sb)
        prevLat = lat
        prevLon = lon
    }
    return sb.toString()
}

private fun encodeValue(value: Int, sb: StringBuilder) {
    var v = if (value < 0) (value shl 1).inv() else (value shl 1)
    while (v >= 0x20) {
        sb.append((((v and 0x1f) or 0x20) + 63).toChar())
        v = v shr 5
    }
    sb.append((v + 63).toChar())
}

fun decodeTrack(encoded: String): List<LatLon> {
    val out = mutableListOf<LatLon>()
    var index = 0
    var lat = 0
    var lon = 0
    while (index < encoded.length) {
        var result = 0
        var shift = 0
        var b: Int
        do {
            b = encoded[index++].code - 63
            result = result or ((b and 0x1f) shl shift)
            shift += 5
        } while (b >= 0x20 && index < encoded.length)
        lat += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)

        result = 0
        shift = 0
        do {
            b = encoded[index++].code - 63
            result = result or ((b and 0x1f) shl shift)
            shift += 5
        } while (b >= 0x20 && index < encoded.length)
        lon += if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)

        out.add(LatLon(lat / 1e5, lon / 1e5))
    }
    return out
}

// ---------------- Small formatters ----------------

private fun fmtKm(m: Double) = "%.2f km".format(m / 1000.0)

private fun fmtDur(ms: Long): String {
    val t = ms / 1000
    val h = t / 3600
    val m = (t % 3600) / 60
    val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun fmtWhen(ms: Long): String =
    SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

// ---------------- The saved map (a light, non-scrolling Google map) ----------------

@Composable
fun SavedRideMap(track: List<LatLon>, modifier: Modifier = Modifier) {
    val points = remember(track) { track.map { LatLng(it.lat, it.lon) } }
    val cameraState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(points.firstOrNull() ?: LatLng(12.9716, 77.5946), 14f)
    }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(loaded, points) {
        if (loaded && points.size >= 2) {
            try {
                val b = LatLngBounds.builder()
                points.forEach { b.include(it) }
                cameraState.move(CameraUpdateFactory.newLatLngBounds(b.build(), 60))
            } catch (e: Exception) {
                // The map was not ready yet
            }
        }
    }

    GoogleMap(
        modifier = modifier,
        cameraPositionState = cameraState,
        googleMapOptionsFactory = { GoogleMapOptions().liteMode(true) },
        uiSettings = MapUiSettings(zoomControlsEnabled = false, mapToolbarEnabled = false),
        onMapLoaded = { loaded = true }
    ) {
        if (points.size >= 2) {
            Polyline(points = points, color = Color(0xFF4285F4), width = 10f)
            Marker(
                state = remember(points) { MarkerState(position = points.first()) },
                title = "Start"
            )
            Marker(
                state = remember(points) { MarkerState(position = points.last()) },
                title = "End",
                icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
            )
        }
    }
}

// ---------------- The "Recent Rides" card ----------------

@Composable
private fun RideStat(value: String, label: String) {
    Column {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 11.sp)
    }
}

@Composable
fun SavedRideCard(ride: SavedRide, onClick: () -> Unit, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${fmtWhen(ride.startedAtMs)}  •  ${ride.source}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                RideStat(fmtKm(ride.distanceM), "Distance")
                RideStat(fmtDur(ride.elapsedMs), "Time")
                RideStat("%.1f km/h".format(ride.avgSpeedKmh), "Average")
                RideStat("%.1f km/h".format(ride.maxSpeedKmh), "Top")
            }
            if (ride.track.size >= 2) {
                RouteShape(
                    track = ride.track,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Text("No track saved for this ride (too short).")
            }
            ResetButton(
                label = "Delete ride",
                message = "Delete this ride and its map from this phone?"
            ) { onDelete() }
        }
    }
}

@Composable
fun SavedRidesSection(
    store: RideStore,
    onDeleted: (Long?) -> Unit,
    onStorageFailure: () -> Unit
) {
    val rides = store.rides
    var previewRide by remember { mutableStateOf<SavedRide?>(null) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Recent Rides (${rides.size})", style = MaterialTheme.typography.titleMedium)
                ResetButton(
                    label = "Reset history",
                    message = "This deletes every saved ride and its map from this phone. It can't be undone.",
                    enabled = rides.isNotEmpty() || store.storageFailed
                ) {
                    if (store.clear()) onDeleted(null) else onStorageFailure()
                }
            }
            if (rides.isEmpty()) {
                Text("No rides recorded yet. Start tracking or start a route to record one.")
            }
            // Only the 10 newest show a map, so the page stays light
            rides.take(10).forEach { ride ->
                key(ride.id) {
                    SavedRideCard(
                        ride = ride,
                        onClick = { previewRide = ride },
                        onDelete = {
                            if (store.delete(ride.id)) onDeleted(ride.id) else onStorageFailure()
                        }
                    )
                }
            }
        }
    }

    previewRide?.let { ride ->
        FullscreenRidePreviewDialog(ride = ride) {
            previewRide = null
        }
    }
}

@Composable
fun FullscreenRidePreviewDialog(ride: SavedRide, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var capturedBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) {
            capturedBitmap = bitmap
            Toast.makeText(context, "Photo attached to ride!", Toast.LENGTH_SHORT).show()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Ride Preview", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("${fmtWhen(ride.startedAtMs)}  •  ${ride.source}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            RideStat(fmtKm(ride.distanceM), "Distance")
                            RideStat(fmtDur(ride.elapsedMs), "Total Time")
                            RideStat(fmtDur(ride.movingMs), "Moving Time")
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            RideStat("%.1f km/h".format(ride.avgSpeedKmh), "Avg Speed")
                            RideStat("%.1f km/h".format(ride.maxSpeedKmh), "Top Speed")
                            RideStat("${(ride.distanceM / 1000.0 * 35).toInt()} kcal", "Est. Energy")
                        }
                    }
                }

                if (ride.track.size >= 2) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Full Route Track", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            RouteShape(
                                track = ride.track,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(300.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    }
                }

                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Ride Photo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        if (capturedBitmap != null) {
                            Image(
                                bitmap = capturedBitmap!!.asImageBitmap(),
                                contentDescription = "Ride Photo",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(240.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop
                            )
                            OutlinedButton(
                                onClick = { cameraLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.CameraAlt, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Retake Photo")
                            }
                        } else {
                            Button(
                                onClick = { cameraLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.CameraAlt, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Take Photo to Save with Ride")
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Done")
                }
            }
        }
    }
}

fun RideSummary.toSaved() = SavedRide(
    id = startedAtMs, source = source, startedAtMs = startedAtMs,
    elapsedMs = elapsedMs, movingMs = movingMs, distanceM = distanceM,
    avgSpeedKmh = avgSpeedKmh, maxSpeedKmh = maxSpeedKmh, track = track
)
private fun SavedRide.toSummary() = RideSummary(
    source = source, startedAtMs = startedAtMs, elapsedMs = elapsedMs, movingMs = movingMs,
    distanceM = distanceM, avgSpeedKmh = avgSpeedKmh, maxSpeedKmh = maxSpeedKmh, track = track
)
