package com.example.motosync

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.motosync.ui.theme.MotoSyncTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MotoSyncTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    DashboardScreen(Modifier.padding(padding))
                }
            }
        }
    }
}

fun arrowFor(direction: Int): String = when (direction) {
    Protocol.DIR_LEFT -> "⬅"
    Protocol.DIR_RIGHT -> "➡"
    Protocol.DIR_UTURN -> "↩"
    Protocol.DIR_ARRIVED -> "⚑"
    else -> "⬆"
}

@Composable
fun DashboardScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val fake = remember { FakeClusterLink() }
    val ble = remember { BleClusterLink(context.applicationContext) }
    var useReal by remember { mutableStateOf(false) }
    fun cl(): ClusterLink = if (useReal) ble else fake
    val link = cl()

    val gps = remember { GpsSource(context) }

    var startQuery by remember { mutableStateOf("") }
    var destQuery by remember { mutableStateOf("") }
    var startResults by remember { mutableStateOf<List<Place>>(emptyList()) }
    var destResults by remember { mutableStateOf<List<Place>>(emptyList()) }
    var selectedStart by remember { mutableStateOf<Place?>(null) }
    var selected by remember { mutableStateOf<Place?>(null) }
    var route by remember { mutableStateOf<Route?>(null) }
    var tracker by remember { mutableStateOf<RouteTracker?>(null) }
    var nav by remember { mutableStateOf<NavState?>(null) }
    var position by remember { mutableStateOf<LatLon?>(null) }
    var status by remember { mutableStateOf("Tap 'Offline test' to check the app, or search for a destination") }
    var simulating by remember { mutableStateOf(false) }
    var liveGps by remember { mutableStateOf(false) }   // true only when riding from "my location"
    var simSpeed by remember { mutableStateOf(1f) }
    var rerouting by remember { mutableStateOf(false) }
    var lastStreet by remember { mutableStateOf("") }

    var buzzStrength by remember { mutableStateOf(50f) }
    var fuelSlider by remember { mutableStateOf(65f) }
    var batterySlider by remember { mutableStateOf(12.6f) }

    fun stopNavigation(message: String) {
        simulating = false
        liveGps = false
        tracker = null
        route = null
        nav = null
        position = null
        lastStreet = ""
        cl().sendNavigation(Protocol.DIR_OFF, 0)
        status = message
    }

    // Called for every new position (real GPS or simulated)
    fun onPosition(pos: LatLon) {
        val t = tracker ?: return
        position = pos
        val s = t.update(pos)
        nav = s
        cl().sendNavigation(s.direction, s.distanceToTurnM)
        if (s.road != lastStreet) {
            lastStreet = s.road
            cl().sendStreet(s.road)
        }
        cl().sendTrip(s.etaMin, s.remainingM)

        if (s.arrived) {
            simulating = false
            liveGps = false
            tracker = null
            status = "You have arrived"
        } else if (s.offRoute && !rerouting) {
            val dest = selected ?: return
            rerouting = true
            status = "Off route, finding a new route..."
            scope.launch {
                try {
                    val r = withContext(Dispatchers.IO) { Routing.route(pos, dest.point) }
                    route = r
                    tracker = RouteTracker(r)
                    status = "New route found (${r.source})"
                } catch (e: Exception) {
                    status = "Reroute failed: ${e.message}"
                } finally {
                    rerouting = false
                }
            }
        }
    }

    fun searchStart() {
        if (startQuery.isBlank()) {
            status = "Type a start place first, or leave it empty to use your location"
            return
        }
        scope.launch {
            status = "Searching start..."
            try {
                val found = withContext(Dispatchers.IO) { Geo.search(startQuery) }
                startResults = found
                status = if (found.isEmpty()) "Start not found. Try adding the city name."
                else "Tap a start result to choose it"
            } catch (e: Exception) {
                status = "Search failed: ${e.message}"
            }
        }
    }

    fun searchDestination() {
        if (destQuery.isBlank()) {
            status = "Type a destination first"
            return
        }
        scope.launch {
            status = "Searching destination..."
            try {
                val found = withContext(Dispatchers.IO) { Geo.search(destQuery) }
                destResults = found
                status = if (found.isEmpty()) "Nothing found. Try adding the city name."
                else "Tap a destination result to choose it"
            } catch (e: Exception) {
                status = "Search failed: ${e.message}"
            }
        }
    }

    fun startNavigation() {
        val dest = selected ?: run {
            status = "Choose a destination first (Search, then tap a result)"
            return
        }
        scope.launch {
            try {
                status = "Finding route..."
                val chosenStart = selectedStart
                val useMyLocation = chosenStart == null && startQuery.isBlank()
                val from = withContext(Dispatchers.IO) {
                    when {
                        chosenStart != null -> chosenStart.point
                        useMyLocation ->
                            gps.lastKnown() ?: throw Exception("no GPS fix yet. Type a start place instead")
                        else ->
                            Geo.search(startQuery).firstOrNull()?.point
                                ?: throw Exception("start place not found, add the city name")
                    }
                }
                val r = withContext(Dispatchers.IO) { Routing.route(from, dest.point) }
                route = r
                tracker = RouteTracker(r)
                lastStreet = ""
                simulating = false
                liveGps = useMyLocation
                val km = "%.1f".format(r.distanceM / 1000.0)
                status = if (useMyLocation) "Route ready (${r.source}): $km km. Ride, or press Simulate drive."
                else "Route ready (${r.source}): $km km. Press Simulate drive."
                onPosition(from)
            } catch (e: Exception) {
                status = "Could not start: ${e.message}"
            }
        }
    }

    // Works with no internet: checks that the app logic is fine
    fun startOfflineTest() {
        val r = demoRoute()
        route = r
        tracker = RouteTracker(r)
        selected = null
        lastStreet = ""
        simulating = false
        liveGps = false
        status = "Offline test route ready. Press Simulate drive."
        onPosition(r.steps.first().start)
    }

    // Phone GPS: ask permission once, then listen
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) gps.start { pos -> if (!simulating && liveGps) onPosition(pos) }
    }
    LaunchedEffect(Unit) {
        if (gps.hasPermission()) {
            gps.start { pos -> if (!simulating && liveGps) onPosition(pos) }
        } else {
            permLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            gps.stop()
            ble.disconnect()
        }
    }

    // Bluetooth permission (nearby devices), then connect
    val blePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) ble.connect()
        else status = "Bluetooth permission denied"
    }

    fun connectPressed() {
        if (useReal) {
            if (ble.hasPermissions()) ble.connect() else blePermLauncher.launch(blePermissions())
        } else {
            fake.connect()
        }
    }

    // Simulated drive: moves along the route, one step per second
    LaunchedEffect(simulating) {
        if (!simulating) return@LaunchedEffect
        val r = route ?: return@LaunchedEffect
        val points = resample(r)
        var i = 0
        while (simulating && i < points.size) {
            onPosition(points[i])
            i += simSpeed.toInt()
            delay(1000)
        }
    }

    Column(
        modifier = modifier
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("MotoSync", style = MaterialTheme.typography.headlineMedium)

        // Turn banner (big and easy to read)
        nav?.let { n ->
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Row(
                    Modifier.padding(16.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(arrowFor(n.direction), fontSize = 72.sp)
                    Column {
                        if (n.arrived) {
                            Text("Arrived", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Text(
                                "${n.distanceToTurnM} m",
                                fontSize = 36.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(n.road.ifBlank { "Unnamed road" }, fontSize = 18.sp)
                            Text(
                                "ETA ${n.etaMin} min  •  ${"%.1f".format(n.remainingM / 1000.0)} km left",
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }

        // Map
        Card(Modifier.fillMaxWidth()) {
            RouteMap(
                route = route,
                current = position,
                follow = simulating || liveGps,
                modifier = Modifier.fillMaxWidth().height(300.dp)
            )
        }

        // Connection
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = useReal,
                        onCheckedChange = { on ->
                            cl().disconnect()
                            useReal = on
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(if (useReal) "Real Bluetooth" else "Demo mode")
                }
                Spacer(Modifier.height(8.dp))
                Text("Cluster: ${link.statusText}")
                Spacer(Modifier.height(8.dp))
                Button(onClick = { if (link.active) link.disconnect() else connectPressed() }) {
                    Text(if (link.active) "Disconnect" else "Connect")
                }
            }
        }

        // Route planner
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Route", style = MaterialTheme.typography.titleMedium)

                // ----- Start -----
                OutlinedTextField(
                    value = startQuery,
                    onValueChange = {
                        startQuery = it
                        selectedStart = null     // typing again clears the earlier choice
                    },
                    label = { Text("Start (empty = my location)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = { searchStart() }) { Text("Search start") }

                startResults.forEach { place ->
                    Text(
                        place.name,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedStart = place
                                startResults = emptyList()
                                status = "Start chosen"
                            }
                            .padding(vertical = 8.dp)
                    )
                }

                selectedStart?.let { s ->
                    Text("From: ${s.name}")
                    OutlinedButton(onClick = {
                        selectedStart = null
                        startQuery = ""
                        status = "Using my location as the start"
                    }) { Text("Use my location") }
                }

                HorizontalDivider()

                // ----- Destination -----
                OutlinedTextField(
                    value = destQuery,
                    onValueChange = { destQuery = it },
                    label = { Text("Destination") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(onClick = { searchDestination() }) { Text("Search destination") }

                destResults.forEach { place ->
                    Text(
                        place.name,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = place
                                destResults = emptyList()
                                status = "Destination chosen"
                            }
                            .padding(vertical = 8.dp)
                    )
                }

                selected?.let { Text("To: ${it.name}") }

                HorizontalDivider()

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { startNavigation() }) { Text("Start") }
                    Button(onClick = { stopNavigation("Navigation stopped") }) { Text("Stop") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (route != null) simulating = true
                        else status = "Press Start (or Offline test) first"
                    }) { Text("Simulate drive") }
                    OutlinedButton(onClick = { startOfflineTest() }) { Text("Offline test") }
                }
                Text("Simulation speed: x${simSpeed.toInt()}")
                Slider(
                    value = simSpeed,
                    onValueChange = { simSpeed = it },
                    valueRange = 1f..5f,
                    steps = 3
                )
                Text(status)
            }
        }

        // Fuel (cluster -> phone)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Fuel (from cluster)", style = MaterialTheme.typography.titleMedium)
                when {
                    !link.fuelKnown -> Text("Waiting for the cluster...")
                    link.fuelPercent == 255 -> Text("⚠ Fuel sensor problem")
                    else -> {
                        Text("${link.fuelPercent}%  •  about ${link.rangeKm} km left")
                        LinearProgressIndicator(
                            progress = { link.fuelPercent.coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (link.fuelPercent < 15) Text("⚠ Low fuel")
                    }
                }
                if (!useReal) {
                    Spacer(Modifier.height(8.dp))
                    Text("Pretend the cluster sent this value:")
                    Slider(
                        value = fuelSlider,
                        onValueChange = {
                            fuelSlider = it
                            fake.simulateFuel(it.toInt(), (it * 3).toInt())
                        },
                        valueRange = 0f..100f
                    )
                    Button(onClick = { fake.simulateFuel(255, 0) }) { Text("Simulate sensor problem") }
                }
            }
        }

        // Battery (cluster -> phone)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Battery (from cluster)", style = MaterialTheme.typography.titleMedium)
                if (!link.batteryKnown) {
                    Text("Waiting for the cluster...")
                } else {
                    Text("%.1f V".format(link.batteryVolts))
                    if (link.batteryVolts < 11.8f) Text("⚠ Low battery")
                }
                if (!useReal) {
                    Slider(
                        value = batterySlider,
                        onValueChange = {
                            batterySlider = it
                            fake.simulateBattery(it)
                        },
                        valueRange = 10f..15f
                    )
                }
            }
        }

        // Buzz settings
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Handle buzz", style = MaterialTheme.typography.titleMedium)
                Text("Strength: ${buzzStrength.toInt()}%")
                Slider(
                    value = buzzStrength,
                    onValueChange = { buzzStrength = it },
                    onValueChangeFinished = { cl().sendBuzzStrength(buzzStrength.toInt()) },
                    valueRange = 0f..100f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { cl().sendTestBuzz(Protocol.BUZZ_LEFT) }) { Text("Left") }
                    Button(onClick = { cl().sendTestBuzz(Protocol.BUZZ_RIGHT) }) { Text("Right") }
                    Button(onClick = { cl().sendTestBuzz(Protocol.BUZZ_UTURN) }) { Text("U-turn") }
                }
            }
        }

        // Log of bytes
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Messages (as bytes)", style = MaterialTheme.typography.titleMedium)
                Text(link.log)
            }
        }
    }
}