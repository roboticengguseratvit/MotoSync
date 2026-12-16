package com.example.motosync

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asAndroidBitmap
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
    var bgBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var rotationAngle by remember { mutableStateOf(0f) }
    val riderName = remember {
        context.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE)
            .getString("rider_name", "Rider") ?: "Rider"
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) {
            bgBitmap = bitmap
            rotationAngle = 0f
            Toast.makeText(context, "Photo captured!", Toast.LENGTH_SHORT).show()
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val bmp = uriToBitmap(context, uri)
            if (bmp != null) {
                bgBitmap = bmp
                rotationAngle = 0f
                Toast.makeText(context, "Photo loaded from gallery!", Toast.LENGTH_SHORT).show()
            }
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
                        Text("Ride Story Card", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("${fmtWhen(ride.startedAtMs)}  •  ${ride.source}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { cameraLauncher.launch(null) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Photo")
                    }
                    OutlinedButton(
                        onClick = { galleryLauncher.launch("image/*") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Gallery")
                    }
                    OutlinedButton(
                        onClick = { rotationAngle = (rotationAngle + 90f) % 360f },
                        modifier = Modifier.weight(1f),
                        enabled = bgBitmap != null
                    ) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Rotate")
                    }
                }

                val storyBitmap = remember(ride, bgBitmap, riderName, rotationAngle) {
                    generateRideStoryBitmap(ride, bgBitmap, riderName, rotationAngle)
                }

                Image(
                    bitmap = storyBitmap.asImageBitmap(),
                    contentDescription = "Ride Story Card",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(460.dp)
                        .clip(RoundedCornerShape(16.dp)),
                    contentScale = ContentScale.Fit
                )

                Button(
                    onClick = {
                        val success = saveBitmapToGallery(context, storyBitmap)
                        if (success) {
                            Toast.makeText(context, "Saved story to phone gallery!", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, "Failed to save image", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32))
                ) {
                    Text("📥 Save Story to Phone Gallery", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Done")
                }
            }
        }
    }
}

fun uriToBitmap(context: Context, uri: android.net.Uri): android.graphics.Bitmap? {
    return try {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        val bitmap = android.graphics.BitmapFactory.decodeStream(inputStream)
        inputStream.close()

        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")?.fileDescriptor
        val orientation = if (descriptor != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
            val exif = android.media.ExifInterface(descriptor)
            exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        } else {
            android.media.ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        }

        if (!matrix.isIdentity) {
            android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } else {
            bitmap
        }
    } catch (e: Exception) {
        null
    }
}

fun generateRideStoryBitmap(ride: SavedRide, bgBitmap: android.graphics.Bitmap?, riderName: String, rotationAngle: Float = 0f): android.graphics.Bitmap {
    val width = 1080
    val height = 1920
    val resultBitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(resultBitmap)

    if (bgBitmap != null) {
        val matrix = android.graphics.Matrix()
        if (rotationAngle != 0f) {
            matrix.postRotate(rotationAngle, bgBitmap.width / 2f, bgBitmap.height / 2f)
        }
        val rotatedBmp = if (rotationAngle != 0f) {
            android.graphics.Bitmap.createBitmap(bgBitmap, 0, 0, bgBitmap.width, bgBitmap.height, matrix, true)
        } else {
            bgBitmap
        }
        val src = android.graphics.Rect(0, 0, rotatedBmp.width, rotatedBmp.height)
        val dst = android.graphics.Rect(0, 0, width, height)
        canvas.drawBitmap(rotatedBmp, src, dst, null)
    } else {
        canvas.drawColor(android.graphics.Color.DKGRAY)
    }

    val paint = android.graphics.Paint().apply {
        shader = android.graphics.LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            intArrayOf(android.graphics.Color.argb(160, 0, 0, 0), android.graphics.Color.TRANSPARENT, android.graphics.Color.argb(200, 0, 0, 0)),
            null, android.graphics.Shader.TileMode.CLAMP
        )
    }
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

    val textPaint = android.graphics.Paint().apply {
        color = android.graphics.Color.WHITE
        isAntiAlias = true
        textSize = 54f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val labelPaint = android.graphics.Paint().apply {
        color = android.graphics.Color.argb(200, 255, 255, 255)
        isAntiAlias = true
        textSize = 32f
    }

    canvas.drawText("Distance", 80f, 130f, labelPaint)
    canvas.drawText(fmtKm(ride.distanceM), 80f, 200f, textPaint)

    canvas.drawText("Moving Time", 420f, 130f, labelPaint)
    canvas.drawText(fmtDur(ride.movingMs), 420f, 200f, textPaint)

    canvas.drawText("Maximum speed", 760f, 130f, labelPaint)
    canvas.drawText("%.0f km/h".format(ride.maxSpeedKmh), 760f, 200f, textPaint)

    if (ride.track.size >= 2) {
        val trackPaint = android.graphics.Paint().apply {
            color = android.graphics.Color.parseColor("#4285F4")
            strokeWidth = 16f
            isAntiAlias = true
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val startPaint = android.graphics.Paint().apply { color = android.graphics.Color.parseColor("#2E7D32"); isAntiAlias = true }
        val endPaint = android.graphics.Paint().apply { color = android.graphics.Color.parseColor("#C62828"); isAntiAlias = true }

        val minLat = ride.track.minOf { it.lat }
        val maxLat = ride.track.maxOf { it.lat }
        val minLon = ride.track.minOf { it.lon }
        val maxLon = ride.track.maxOf { it.lon }
        val cosLat = kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2))
        val w = kotlin.math.max((maxLon - minLon) * cosLat, 1e-7)
        val h = kotlin.math.max(maxLat - minLat, 1e-7)

        val mapLeft = 100f
        val mapTop = 450f
        val mapWidth = 880f
        val mapHeight = 1000f

        val scale = kotlin.math.min(mapWidth / w, mapHeight / h)
        val offX = mapLeft + (mapWidth - (w * scale).toFloat()) / 2f
        val offY = mapTop + (mapHeight - (h * scale).toFloat()) / 2f

        fun toPx(p: LatLon): android.graphics.PointF {
            val x = offX + ((p.lon - minLon) * cosLat * scale).toFloat()
            val y = mapTop + mapHeight - (offY - mapTop) - ((p.lat - minLat) * scale).toFloat()
            return android.graphics.PointF(x, y)
        }

        val path = android.graphics.Path()
        ride.track.forEachIndexed { i, p ->
            val pt = toPx(p)
            if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
        }
        canvas.drawPath(path, trackPaint)

        val firstPt = toPx(ride.track.first())
        val lastPt = toPx(ride.track.last())
        canvas.drawCircle(firstPt.x, firstPt.y, 22f, startPaint)
        canvas.drawCircle(lastPt.x, lastPt.y, 22f, endPaint)
    }

    val namePaint = android.graphics.Paint().apply {
        color = android.graphics.Color.WHITE
        isAntiAlias = true
        textSize = 80f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    val datePaint = android.graphics.Paint().apply {
        color = android.graphics.Color.argb(200, 255, 255, 255)
        isAntiAlias = true
        textSize = 38f
    }

    canvas.drawText(riderName, 80f, height - 200f, namePaint)
    canvas.drawText(SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ride.startedAtMs)), 80f, height - 120f, datePaint)

    return resultBitmap
}

fun saveBitmapToGallery(context: Context, bitmap: android.graphics.Bitmap): Boolean {
    return try {
        val filename = "MotoSync_Story_${System.currentTimeMillis()}.jpg"
        val fos = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/MotoSync")
            }
            val uri = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            uri?.let { context.contentResolver.openOutputStream(it) }
        } else {
            val imagesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
            val dir = File(imagesDir, "MotoSync").apply { mkdirs() }
            val image = File(dir, filename)
            java.io.FileOutputStream(image)
        }
        fos?.use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it)
            true
        } ?: false
    } catch (e: Exception) {
        false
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
