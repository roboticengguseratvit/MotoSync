package com.example.motosync

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState

@Composable
fun RouteMap(
    route: Route?,
    current: LatLon?,          // position along the route (real or simulated)
    follow: Boolean,           // move the camera with the rider
    showYouMarker: Boolean,    // show our own marker (used for the simulated drive)
    myLocation: LatLon?,       // the phone's real location
    locationGranted: Boolean,  // true once the location permission is allowed
    onTouching: (Boolean) -> Unit,   // true while a finger is on the map
    modifier: Modifier = Modifier
) {
    val cameraState = rememberCameraPositionState {
        // Starts over Bengaluru until the phone's location or a route is known
        position = CameraPosition.fromLatLngZoom(LatLng(12.9716, 77.5946), 11f)
    }
    var mapLoaded by remember { mutableStateOf(false) }
    var centered by remember { mutableStateOf(false) }

    // After the user moves the map, stop auto-following for a few seconds
    var pausedUntil by remember { mutableStateOf(0L) }
    val touchCallback by rememberUpdatedState(onTouching)

    val points = remember(route) {
        route?.steps?.flatMap { it.path }?.map { LatLng(it.lat, it.lon) } ?: emptyList()
    }

    // Show the user's own location when the app opens
    LaunchedEffect(mapLoaded, myLocation, route) {
        if (mapLoaded && !centered && route == null && myLocation != null) {
            try {
                cameraState.animate(
                    CameraUpdateFactory.newLatLngZoom(LatLng(myLocation.lat, myLocation.lon), 15f)
                )
                centered = true
            } catch (e: Exception) {
            }
        }
    }

    // Show the whole route when a new one is made
    LaunchedEffect(points, mapLoaded) {
        if (mapLoaded && points.size >= 2) {
            try {
                val b = LatLngBounds.builder()
                points.forEach { b.include(it) }
                cameraState.animate(CameraUpdateFactory.newLatLngBounds(b.build(), 100))
            } catch (e: Exception) {
                // The map was not ready yet, it will be fine on the next update
            }
        }
    }

    // Follow the rider while driving (paused while the user is exploring the map)
    LaunchedEffect(current, follow, mapLoaded) {
        if (mapLoaded && follow && current != null && System.currentTimeMillis() > pausedUntil) {
            try {
                cameraState.animate(
                    CameraUpdateFactory.newLatLngZoom(LatLng(current.lat, current.lon), 17f),
                    700
                )
            } catch (e: Exception) {
            }
        }
    }

    // The Box watches the touches (without using them) and tells the page
    // to stop scrolling while a finger is on the map.
    Box(
        modifier = modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val down = event.changes.any { it.pressed }
                    touchCallback(down)
                    if (down) pausedUntil = System.currentTimeMillis() + 6000
                }
            }
        }
    ) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraState,
            properties = MapProperties(isMyLocationEnabled = locationGranted),
            uiSettings = MapUiSettings(
                zoomControlsEnabled = false,
                myLocationButtonEnabled = locationGranted,
                scrollGesturesEnabled = true,
                zoomGesturesEnabled = true,
                rotationGesturesEnabled = true,
                tiltGesturesEnabled = true
            ),
            onMapLoaded = { mapLoaded = true }
        ) {
            if (points.size >= 2) {
                Polyline(points = points, color = Color(0xFF4285F4), width = 14f)

                val start = points.first()
                val end = points.last()
                Marker(
                    state = remember(start) { MarkerState(position = start) },
                    title = "Start"
                )
                Marker(
                    state = remember(end) { MarkerState(position = end) },
                    title = "Destination",
                    icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                )
            }
            if (showYouMarker && current != null) {
                val here = LatLng(current.lat, current.lon)
                Marker(
                    state = remember(here) { MarkerState(position = here) },
                    title = "You",
                    icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)
                )
            }
        }
    }
}