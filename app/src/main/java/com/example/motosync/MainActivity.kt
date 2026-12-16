package com.example.motosync

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import java.util.UUID
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.motosync.ui.theme.MotoSyncTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import motosync.security.BlePayloadError
import motosync.security.BlePayloadKind
import motosync.security.BlePayloadValidation

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val prefs = remember { context.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE) }
            var themeMode by remember { mutableStateOf(prefs.getString("theme_mode", "system") ?: "system") }
            val darkTheme = when (themeMode) {
                "dark" -> true
                "light" -> false
                else -> isSystemInDarkTheme()
            }

            MotoSyncTheme(darkTheme = darkTheme) {
                var isLoggedIn by remember { mutableStateOf(prefs.getBoolean("is_logged_in", false)) }
                var riderName by remember { mutableStateOf(prefs.getString("rider_name", "") ?: "") }

                if (!isLoggedIn) {
                    LoginScreen(
                        initialName = riderName,
                        onLoginSuccess = { name ->
                            riderName = name
                            prefs.edit()
                                .putBoolean("is_logged_in", true)
                                .putString("rider_name", name)
                                .apply()
                            isLoggedIn = true
                        }
                    )
                } else {
                    MainAppScaffold(
                        riderName = riderName,
                        darkTheme = darkTheme,
                        onToggleTheme = {
                            val newMode = if (darkTheme) "light" else "dark"
                            themeMode = newMode
                            prefs.edit().putString("theme_mode", newMode).apply()
                        },
                        onLogout = {
                            prefs.edit().putBoolean("is_logged_in", false).apply()
                            isLoggedIn = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun LoginScreen(initialName: String, onLoginSuccess: (String) -> Unit) {
    var name by remember { mutableStateOf(initialName) }
    var email by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf("") }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(96.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Navigation,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Text("MotoSync", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("Smart Motorcycle HUD & Tracking", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(32.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { name = it; errorMessage = "" },
                label = { Text("Rider Name") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = email,
                onValueChange = { email = it; errorMessage = "" },
                label = { Text("Email Address") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                modifier = Modifier.fillMaxWidth()
            )

            if (errorMessage.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Spacer(Modifier.height(24.dp))

            Button(
                onClick = {
                    if (name.isBlank() || email.isBlank()) {
                        errorMessage = "Please enter both your name and email."
                    } else if (!email.contains("@")) {
                        errorMessage = "Please enter a valid email address."
                    } else {
                        onLoginSuccess(name.trim())
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text("Start Riding / Log In", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppScaffold(riderName: String, darkTheme: Boolean, onToggleTheme: () -> Unit, onLogout: () -> Unit) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var currentScreen by remember { mutableStateOf("dashboard") } // "dashboard", "group_ride", "ride_history", "color_picker"

    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE) }
    var riderColorHex by remember { mutableStateOf(prefs.getString("rider_color", "#00E5FF") ?: "#00E5FF") }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Spacer(Modifier.height(16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = Color(android.graphics.Color.parseColor(riderColorHex)),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = Color.Black)
                        }
                    }
                    Text(riderName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("MotoSync Rider", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                HorizontalDivider(Modifier.padding(vertical = 8.dp))

                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("Dashboard HUD") },
                    selected = currentScreen == "dashboard",
                    onClick = {
                        currentScreen = "dashboard"
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )

                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.Group, contentDescription = null) },
                    label = { Text("Ride with a Friend") },
                    selected = currentScreen == "group_ride",
                    onClick = {
                        currentScreen = "group_ride"
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )

                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.Timeline, contentDescription = null) },
                    label = { Text("Recent Ride History") },
                    selected = currentScreen == "ride_history",
                    onClick = {
                        currentScreen = "ride_history"
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )

                NavigationDrawerItem(
                    icon = { Icon(Icons.Default.Palette, contentDescription = null) },
                    label = { Text("Custom Rider Color") },
                    selected = currentScreen == "color_picker",
                    onClick = {
                        currentScreen = "color_picker"
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )

                HorizontalDivider(Modifier.padding(vertical = 8.dp))

                NavigationDrawerItem(
                    icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null) },
                    label = { Text("Log Out") },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        onLogout()
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
        }
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("MotoSync HUD", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("Rider: $riderName", fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Default.Menu, contentDescription = "Open Sidebar Menu")
                        }
                    },
                    actions = {
                        IconButton(onClick = onToggleTheme) {
                            Icon(
                                if (darkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "Toggle Theme"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                )
            }
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (currentScreen) {
                    "group_ride" -> {
                        val recorder = remember { RideRecorder() }
                        val rideStore = remember { RideStore(context.applicationContext) }
                        Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
                            GroupRideCard(recorder, rideStore.summaries, riderName)
                        }
                    }
                    "ride_history" -> {
                        val rideStore = remember { RideStore(context.applicationContext) }
                        Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
                            SavedRidesSection(
                                store = rideStore,
                                onDeleted = {},
                                onStorageFailure = {}
                            )
                        }
                    }
                    "color_picker" -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Choose Your Comparison Color", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text("Select the color that represents you on the rider tracker and comparison meters.", style = MaterialTheme.typography.bodyMedium)

                            val colors = listOf(
                                "#00E5FF" to "Electric Cyan",
                                "#00E676" to "Neon Green",
                                "#29B6F6" to "Electric Blue",
                                "#FF4081" to "Hot Pink",
                                "#FF9100" to "Sunset Orange",
                                "#E040FB" to "Electric Purple"
                            )
                            colors.forEach { (hex, name) ->
                                Button(
                                    onClick = {
                                        riderColorHex = hex
                                        prefs.edit().putString("rider_color", hex).apply()
                                        Toast.makeText(context, "Color set to $name", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.fillMaxWidth().height(50.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(android.graphics.Color.parseColor(hex)))
                                ) {
                                    Text(name, fontWeight = FontWeight.Bold, color = Color.Black)
                                }
                            }
                        }
                    }
                    else -> {
                        DashboardScreen(Modifier.fillMaxSize())
                    }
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

fun maneuverLabelFor(direction: Int): String = when (direction) {
    Protocol.DIR_LEFT -> "Turn Left"
    Protocol.DIR_RIGHT -> "Turn Right"
    Protocol.DIR_UTURN -> "Make U-Turn"
    Protocol.DIR_ARRIVED -> "Arrived"
    else -> "Continue Straight"
}

@Composable
fun CardHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

// One line that shows what the GPS is doing (updates every second)
@Composable
fun GpsStatusLine(gps: LocationTracker, granted: Boolean) {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val text = when {
        !granted -> "GPS: location permission not allowed"
        !gps.servicesOn() -> "GPS: Location is switched off on the phone"
        gps.lastFixTimeMs == 0L -> "GPS: no fix yet (go near a window or outside)"
        else -> {
            val age = ((now - gps.lastFixTimeMs) / 1000).coerceAtLeast(0)
            "GPS: ${(gps.lastAccuracyM ?: 0f).toInt()} m accuracy, $age s ago (${gps.lastProvider})"
        }
    }
    Text(text)
}

@Composable
fun DashboardScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    val riderName = remember {
        context.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE)
            .getString("rider_name", "Guest Rider") ?: "Guest Rider"
    }

    val fake = remember { FakeClusterLink() }
    val ble = remember { BleClusterLink(context.applicationContext) }
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    DisposableEffect(lifecycle, ble) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) ble.refreshTelemetry()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    var useReal by remember { mutableStateOf(false) }
    fun cl(): ClusterLink = if (useReal) ble else fake
    val link = cl()

    val gps = remember { LocationTracker(context) }

    // The phone's own location
    var locationGranted by remember { mutableStateOf(gps.hasPermission()) }
    var myPos by remember { mutableStateOf<LatLon?>(gps.lastKnown()) }
    var useMyLocation by remember { mutableStateOf(true) }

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
    var liveGps by remember { mutableStateOf(false) }   // true during live navigation from my location
    var simSpeed by remember { mutableStateOf(1f) }
    var rerouting by remember { mutableStateOf(false) }
    var lastStreet by remember { mutableStateOf("") }
    var mapTouched by remember { mutableStateOf(false) }   // true while a finger is on the map

    // Ride tracking
    val recorder = remember { RideRecorder() }
    val rideStore = remember { RideStore(context.applicationContext) }
    val rides = rideStore.summaries
    var lastRide by remember { mutableStateOf<RideSummary?>(null) }
    LaunchedEffect(rideStore) {
        if (rideStore.storageFailed) {
            Toast.makeText(context, "Could not load or clean up local ride history", Toast.LENGTH_SHORT).show()
        }
    }
    var freeRide by remember { mutableStateOf(false) }     // recording without a route
    var showLocationDialog by remember { mutableStateOf(false) }

    var buzzStrength by remember { mutableStateOf(50f) }
    var fuelSlider by remember { mutableStateOf(65f) }
    var batterySlider by remember { mutableStateOf(12.6f) }

    // Keep the screen on while navigating or recording
    SideEffect { view.keepScreenOn = liveGps || simulating || recorder.active }

    // Ends the ride, saves it, and shows the summary at the top of the page
    fun finishRide() {
        val ride = recorder.finish() ?: return
        freeRide = false
        if (ride.distanceM < 2.0) {
            status = "Ride was too short to save (under 2 m)"
            return
        }
        if (!rideStore.add(ride.toSaved())) {
            Toast.makeText(context, "Could not save local ride history", Toast.LENGTH_SHORT).show()
            return
        }
        lastRide = ride
        scope.launch { scrollState.animateScrollTo(0) }
    }

    fun stopNavigation(message: String) {
        if (recorder.active) finishRide()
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
    fun onPosition(pos: LatLon, accuracy: Float = 5f) {
        val t = tracker ?: return
        position = pos
        recorder.add(pos, accuracy)
        val s = t.update(pos)
        nav = s
        cl().sendNavigation(s.direction, s.distanceToTurnM)
        if (s.road != lastStreet) {
            val street = Protocol.encodeStreet(s.road)
            if (BlePayloadValidation.validate(BlePayloadKind.Street, street) == BlePayloadError.None) {
                lastStreet = s.road
            }
            cl().sendStreet(s.road)
        }
        cl().sendTrip(s.etaMin, s.remainingM)

        if (s.arrived) {
            simulating = false
            liveGps = false
            tracker = null
            status = "You have arrived"
            if (recorder.active) finishRide()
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

    // Listens to the phone's GPS (keeps myPos fresh, drives live navigation and free rides)
    fun startGps() {
        gps.start { pos, accuracy ->
            myPos = pos
            if (accuracy <= 100f) {
                if (freeRide) {
                    recorder.add(pos, accuracy)
                    position = pos
                }
                else if (!simulating && liveGps) onPosition(pos, accuracy)
            }
        }
    }

    // Location permission (precise and approximate)
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val ok = result.values.any { it }
        locationGranted = ok
        if (ok) {
            if (myPos == null) myPos = gps.lastKnown()
            startGps()
            status = "Location allowed. Tap the button again."
        } else {
            status = "Location permission denied. Allow it in Settings, or switch off 'Use my current location'."
        }
    }
    LaunchedEffect(Unit) {
        if (gps.hasPermission()) {
            locationGranted = true
            startGps()
        } else {
            permLauncher.launch(locationPermissions)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            view.keepScreenOn = false
            gps.stop()
            ble.disconnect()
        }
    }

    fun searchStart() {
        if (startQuery.isBlank()) {
            status = "Type a start place first"
            return
        }
        scope.launch {
            status = "Searching start..."
            try {
                val found = withContext(Dispatchers.IO) { Geo.search(startQuery, myPos) }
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
                val found = withContext(Dispatchers.IO) { Geo.search(destQuery, myPos) }
                destResults = found
                status = if (found.isEmpty()) "Nothing found. Try adding the city name."
                else "Found ${found.size} places. Tap one to choose it"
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
        if (useMyLocation && !gps.hasPermission()) {
            status = "Allow location when asked, then tap Start again"
            permLauncher.launch(locationPermissions)
            return
        }
        scope.launch {
            try {
                status = "Finding route..."
                val fromMyLocation = useMyLocation
                val from: LatLon = if (fromMyLocation) {
                    if (!gps.servicesOn()) {
                        throw Exception("Location is switched off on the phone. Turn it on and try again")
                    }
                    if (!gps.isRunning()) startGps()
                    status = "Getting your location..."
                    var p = myPos ?: gps.lastKnown()
                    var waited = 0
                    while (p == null && waited < 15000) {
                        delay(500)
                        waited += 500
                        p = myPos ?: gps.lastKnown()
                    }
                    p ?: throw Exception(
                        "no GPS fix yet. Go near a window or outside, check the GPS line, or switch off 'Use my current location'"
                    )
                } else {
                    val chosen = selectedStart
                    withContext(Dispatchers.IO) {
                        chosen?.point
                            ?: Geo.search(startQuery, myPos).firstOrNull()?.point
                            ?: throw Exception("start place not found, add the city name")
                    }
                }
                status = "Finding route..."
                val r = withContext(Dispatchers.IO) { Routing.route(from, dest.point) }

                if (recorder.active) finishRide()
                route = r
                tracker = RouteTracker(r)
                lastStreet = ""
                simulating = false
                liveGps = fromMyLocation
                val km = "%.1f".format(r.distanceM / 1000.0)
                if (fromMyLocation) {
                    recorder.start("Live")
                    status = "Live navigation on (${r.source}): $km km. Recording your ride."
                } else {
                    status = "Route ready (${r.source}): $km km. Press Simulate drive."
                }
                onPosition(from)
            } catch (e: Exception) {
                status = "Could not start: ${e.message}"
            }
        }
    }

    // Works with no internet: checks that the app logic is fine
    fun startOfflineTest() {
        if (recorder.active) finishRide()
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

    // Simulated drive: records a ride too
    fun startSimulation() {
        if (route == null) {
            status = "Press Start (or Offline test) first"
            return
        }
        if (recorder.active) finishRide()
        recorder.start("Simulated")
        simulating = true
        status = "Simulated drive running. Recording your ride."
    }

    // A ride with no route, using the phone's GPS (like Strava)
    fun startFreeRide() {
        if (tracker != null) {
            status = "Stop navigation first, or just use Start live navigation"
            return
        }
        if (!gps.hasPermission()) {
            status = "Allow location when asked, then tap the button again"
            permLauncher.launch(locationPermissions)
            return
        }
        if (!gps.servicesOn()) {
            status = "Location is switched off on the phone. Turn it on and try again"
            return
        }
        if (recorder.active) finishRide()
        if (!gps.isRunning()) startGps()
        recorder.start("Standalone Tracker")
        freeRide = true
        status = "Standalone GPS tracking started! Your path is being recorded."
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
            .verticalScroll(scrollState, enabled = !mapTouched),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("MotoSync", style = MaterialTheme.typography.headlineMedium)

        // Summary of the ride that just finished
        lastRide?.let { ride ->
            val previous = if (rides.size >= 2) rides[rides.size - 2] else null
            RideSummaryCard(ride, previous, onDismiss = { lastRide = null })
        }

        // Live numbers while a ride is being recorded
        if (recorder.active) RecordingCard(recorder)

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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                if (simulating) "SIMULATED DRIVE"
                                else if (liveGps) "LIVE NAVIGATION"
                                else "ROUTE PREVIEW",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text("•", fontSize = 11.sp)
                            Text(
                                maneuverLabelFor(n.direction),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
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
                follow = freeRide || simulating || liveGps,
                showYouMarker = freeRide || simulating || liveGps,
                myLocation = myPos,
                locationGranted = locationGranted,
                onTouching = { mapTouched = it },
                modifier = Modifier.fillMaxWidth().height(300.dp)
            )
        }

        // Connection
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                CardHeader(Icons.Default.Bluetooth, "Cluster Connection")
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
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CardHeader(Icons.Default.Navigation, "Route Planner")

                // ----- Start -----
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.MyLocation, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = useMyLocation,
                                onCheckedChange = { on ->
                                    useMyLocation = on
                                    if (on && !gps.hasPermission()) {
                                        permLauncher.launch(locationPermissions)
                                    }
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Use my current location", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }

                        if (useMyLocation) {
                            Text(
                                if (!locationGranted) "Start: allow location to use it"
                                else if (myPos != null) "Start: My current location (Live GPS)"
                                else "Start: Waiting for GPS fix...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            GpsStatusLine(gps, locationGranted)
                            OutlinedButton(
                                onClick = {
                                    gps.stop()
                                    startGps()
                                    status = "Refreshing GPS..."
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Refresh GPS")
                            }
                        } else {
                            OutlinedTextField(
                                value = startQuery,
                                onValueChange = {
                                    startQuery = it
                                    selectedStart = null
                                },
                                label = { Text("Start place / Address") },
                                singleLine = true,
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { searchStart() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Search Start")
                            }

                            startResults.forEach { place ->
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedStart = place
                                            startResults = emptyList()
                                            status = "Start chosen"
                                        },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                                ) {
                                    Text(
                                        place.name,
                                        modifier = Modifier.padding(12.dp),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }

                            selectedStart?.let { s ->
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(
                                        "From: ${s.name}",
                                        modifier = Modifier.padding(8.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                    }
                }

                // ----- Destination -----
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = MaterialTheme.shapes.medium
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Place, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Destination", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }

                        OutlinedTextField(
                            value = destQuery,
                            onValueChange = { destQuery = it },
                            label = { Text("Search destination...") },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { searchDestination() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Search Destination")
                        }

                        destResults.forEach { place ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = place
                                        destResults = emptyList()
                                        status = "Destination chosen"
                                    },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                            ) {
                                Text(
                                    place.name,
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }

                        selected?.let { dest ->
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.small
                            ) {
                                Text(
                                    "To: ${dest.name}",
                                    modifier = Modifier.padding(8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                // Action Buttons
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { startNavigation() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (useMyLocation) "Start Nav" else "Start Route")
                    }
                    OutlinedButton(
                        onClick = { stopNavigation("Navigation stopped") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { startSimulation() },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
                    ) {
                        Text("Simulate Drive")
                    }
                    OutlinedButton(
                        onClick = { startOfflineTest() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Offline Test")
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Simulation speed: x${simSpeed.toInt()}  (about ${(36 * simSpeed).toInt()} km/h)", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = simSpeed,
                        onValueChange = { simSpeed = it },
                        valueRange = 1f..5f,
                        steps = 3
                    )
                }

                if (status.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            status,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        // Standalone GPS Path Tracker (No route needed)
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardHeader(Icons.Default.Timeline, "Standalone GPS Path Tracker")
                Text("Track your path, distance, and speed instantly using GPS without entering any route or destination.")
                Button(
                    onClick = {
                        if (freeRide) {
                            finishRide()
                        } else {
                            if (!gps.hasPermission()) {
                                status = "Allow location when asked, then tap the button again"
                                permLauncher.launch(locationPermissions)
                            } else if (!gps.servicesOn()) {
                                showLocationDialog = true
                            } else {
                                startFreeRide()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (freeRide) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Text(if (freeRide) "Stop Tracking & Save" else "Start Tracking")
                }
            }
        }

        if (showLocationDialog) {
            AlertDialog(
                onDismissRequest = { showLocationDialog = false },
                title = { Text("Location Services Disabled") },
                text = { Text("MotoSync needs location services turned on to track your ride path. Would you like to open location settings?") },
                confirmButton = {
                    TextButton(onClick = {
                        showLocationDialog = false
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }) { Text("Turn on Location") }
                },
                dismissButton = {
                    TextButton(onClick = { showLocationDialog = false }) { Text("Cancel") }
                }
            )
        }



        // Ride with a friend feature (Cloud Room Sync & Invite links)
        GroupRideCard(recorder, rides, riderName)

        // Fuel (cluster -> phone)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                CardHeader(Icons.Default.LocalGasStation, "Fuel (from cluster)")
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
                CardHeader(Icons.Default.BatteryChargingFull, "Battery (from cluster)")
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
                CardHeader(Icons.Default.Vibration, "Handle Buzz")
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

        // Redacted message diagnostics
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Message diagnostics", style = MaterialTheme.typography.titleMedium)
                Text(link.log)
            }
        }
    }
}

private const val SUPABASE_URL = "https://faxdgueytxaeiyvxrxiq.supabase.co"
private const val SUPABASE_KEY = "sb_publishable_2urakqz08gu2dhTRWP0S-A_Nb0J_rch"

@Composable
fun GroupRideCard(userRecorder: RideRecorder, userRides: List<RideSummary>, riderName: String) {
    var mode by remember { mutableStateOf("HOST") } // "HOST" or "JOIN"
    var roomCodeInput by remember { mutableStateOf("") }
    var activeRoomCode by remember { mutableStateOf<String?>(null) }
    var groupActive by remember { mutableStateOf(false) }

    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("motosync_prefs", Context.MODE_PRIVATE) }
    val riderColorHex = prefs.getString("rider_color", "#00E5FF") ?: "#00E5FF"

    var friendDistanceM by remember { mutableStateOf(0.0) }
    var friendSpeedKmh by remember { mutableStateOf(0.0) }
    var friendActiveName by remember { mutableStateOf("") }
    var friendTrack by remember { mutableStateOf<List<LatLon>>(emptyList()) }

    val deviceId = remember {
        var id = prefs.getString("device_id", null)
        if (id == null) {
            id = "dev_" + UUID.randomUUID().toString().take(6)
            prefs.edit().putString("device_id", id).apply()
        }
        id
    }

    LaunchedEffect(groupActive, activeRoomCode, riderName, deviceId) {
        if (!groupActive || activeRoomCode == null) return@LaunchedEffect
        val code = activeRoomCode!!
        val urlBase = SUPABASE_URL.trimEnd('/')

        while (groupActive) {
            val dist = if (userRecorder.active) userRecorder.distanceM else userRides.lastOrNull()?.distanceM ?: 0.0
            val speed = if (userRecorder.active) userRecorder.currentSpeedKmh else userRides.lastOrNull()?.avgSpeedKmh ?: 0.0
            val myTrack = if (userRecorder.active) userRecorder.track else userRides.lastOrNull()?.track ?: emptyList()
            val recentTrack = myTrack.takeLast(150)

            val trackJson = org.json.JSONArray().apply {
                recentTrack.forEach { p -> put(org.json.JSONObject().put("lat", p.lat).put("lon", p.lon)) }
            }.toString()

            withContext(Dispatchers.IO) {
                // 1. Upsert telemetry & track to Supabase
                runCatching {
                    val url = java.net.URL("$urlBase/rest/v1/group_ride_members")
                    val conn = url.openConnection() as java.net.HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("apikey", SUPABASE_KEY)
                    conn.setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.setRequestProperty("Prefer", "resolution=merge-duplicates")
                    conn.doOutput = true

                    val json = org.json.JSONObject()
                        .put("room_code", code)
                        .put("device_id", deviceId)
                        .put("name", riderName)
                        .put("distance_m", dist)
                        .put("speed_kmh", speed)
                        .put("track_json", trackJson)
                        .put("updated_at", System.currentTimeMillis())
                        .toString()

                    conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode
                }

                // 2. Fetch room members from Supabase
                runCatching {
                    val url = java.net.URL("$urlBase/rest/v1/group_ride_members?room_code=eq.$code&select=*")
                    val conn = url.openConnection() as java.net.HttpURLConnection
                    conn.requestMethod = "GET"
                    conn.setRequestProperty("apikey", SUPABASE_KEY)
                    conn.setRequestProperty("Authorization", "Bearer $SUPABASE_KEY")

                    if (conn.responseCode == 200) {
                        val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                        val jsonArray = org.json.JSONArray(responseText)
                        var foundFriend = false
                        for (i in 0 until jsonArray.length()) {
                            val obj = jsonArray.getJSONObject(i)
                            val devId = obj.optString("device_id")
                            if (devId != deviceId) {
                                val name = obj.optString("name", "Friend")
                                val dist = obj.optDouble("distance_m", 0.0)
                                val speed = obj.optDouble("speed_kmh", 0.0)
                                val tStr = obj.optString("track_json", "[]")
                                val fTrack = mutableListOf<LatLon>()
                                try {
                                    val tArr = org.json.JSONArray(tStr)
                                    for (j in 0 until tArr.length()) {
                                        val pt = tArr.getJSONObject(j)
                                        fTrack.add(LatLon(pt.getDouble("lat"), pt.getDouble("lon")))
                                    }
                                } catch (e: Exception) {}

                                foundFriend = true
                                withContext(Dispatchers.Main) {
                                    friendActiveName = name
                                    friendDistanceM = dist
                                    friendSpeedKmh = speed
                                    friendTrack = fTrack
                                }
                            }
                        }
                        if (!foundFriend) {
                            withContext(Dispatchers.Main) {
                                friendActiveName = ""
                                friendDistanceM = 0.0
                                friendSpeedKmh = 0.0
                                friendTrack = emptyList()
                            }
                        }
                    }
                }
            }

            delay(2500)
        }
    }

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Group, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                Text("Ride with a Friend (Supabase Cloud)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Text("Connect with friends in the same room using Supabase.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onTertiaryContainer)

            if (!groupActive) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { mode = "HOST" },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (mode == "HOST") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (mode == "HOST") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Text("1. Create Room")
                    }
                    Button(
                        onClick = { mode = "JOIN" },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (mode == "JOIN") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (mode == "JOIN") MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    ) {
                        Text("2. Join Room")
                    }
                }

                if (mode == "HOST") {
                    val generatedCode = remember { "MOTO" + (1000..9999).random() }
                    val inviteLink = "https://motosync.app/join?room=$generatedCode"

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Your Room Code:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(generatedCode, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MaterialTheme.colorScheme.primary)
                                OutlinedButton(onClick = {
                                    val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MotoSync Invite", inviteLink))
                                    android.widget.Toast.makeText(ctx, "Invite link copied!", android.widget.Toast.LENGTH_SHORT).show()
                                }) {
                                    Text("Copy Link")
                                }
                            }
                        }

                        Button(
                            onClick = {
                                activeRoomCode = generatedCode
                                groupActive = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start Hosting Room ($generatedCode)")
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = roomCodeInput,
                            onValueChange = { roomCodeInput = it },
                            label = { Text("Enter Room Code or Paste Invite Link") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(
                            onClick = {
                                val code = parseRoomCode(roomCodeInput)
                                if (code.isNotBlank()) {
                                    activeRoomCode = code
                                    groupActive = true
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = roomCodeInput.isNotBlank()
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Join Room & Start Syncing")
                        }
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("🟢 Connected to Room: $activeRoomCode", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFF2E7D32))
                            TextButton(onClick = {
                                groupActive = false
                                activeRoomCode = null
                                friendActiveName = ""
                            }) {
                                Text("Leave", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                            }
                        }

                        Text(if (friendActiveName.isNotBlank()) "Friend Connected: $friendActiveName" else "Waiting for friend to join...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        HorizontalDivider()

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val myDist = if (userRecorder.active) userRecorder.distanceM else userRides.lastOrNull()?.distanceM ?: 0.0
                            val mySpeed = if (userRecorder.active) userRecorder.currentSpeedKmh else userRides.lastOrNull()?.avgSpeedKmh ?: 0.0
                            Column {
                                Text("You ($riderName)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                Text(formatKm(myDist), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("%.1f km/h".format(mySpeed), fontSize = 11.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(if (friendActiveName.isNotBlank()) friendActiveName else "Friend", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
                                Text(formatKm(friendDistanceM), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("%.1f km/h".format(friendSpeedKmh), fontSize = 11.sp)
                            }
                        }

                        val myDist = if (userRecorder.active) userRecorder.distanceM else userRides.lastOrNull()?.distanceM ?: 0.0
                        val diffM = myDist - friendDistanceM
                        val statusText = when {
                            friendActiveName.isBlank() -> "Share room code $activeRoomCode or invite link with your friend."
                            diffM > 10.0 -> "You are ahead by %.0f meters! 🚀".format(diffM)
                            diffM < -10.0 -> "$friendActiveName is ahead by %.0f meters. Push harder! 🏁".format(abs(diffM))
                            else -> "Neck and neck! 🤝"
                        }
                        Text(statusText, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

fun parseRoomCode(input: String): String {
    val clean = input.trim().uppercase()
    return if (clean.contains("ROOM=")) {
        clean.substringAfter("ROOM=").substringBefore("&").uppercase()
    } else {
        clean
    }
}