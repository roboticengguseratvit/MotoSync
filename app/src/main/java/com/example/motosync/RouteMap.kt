package com.example.motosync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.google.android.gms.maps.CameraUpdateFactory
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

@Composable
fun RouteMap(
    route: Route?,
    current: LatLon?,
    follow: Boolean,
    modifier: Modifier = Modifier
) {
    val cameraState = rememberCameraPositionState {
        // Starts over Bengaluru until a route or position is known
        position = CameraPosition.fromLatLngZoom(LatLng(12.9716, 77.5946), 11f)
    }
    var mapLoaded by remember { mutableStateOf(false) }

    val points = remember(route) {
        route?.steps?.flatMap { it.path }?.map { LatLng(it.lat, it.lon) } ?: emptyList()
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

    // Follow the rider while driving
    LaunchedEffect(current, follow, mapLoaded) {
        if (mapLoaded && follow && current != null) {
            try {
                cameraState.animate(
                    CameraUpdateFactory.newLatLngZoom(LatLng(current.lat, current.lon), 17f),
                    700
                )
            } catch (e: Exception) {
            }
        }
    }

    GoogleMap(
        modifier = modifier,
        cameraPositionState = cameraState,
        uiSettings = MapUiSettings(zoomControlsEnabled = false),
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
        if (current != null) {
            val here = LatLng(current.lat, current.lon)
            Marker(
                state = remember(here) { MarkerState(position = here) },
                title = "You",
                icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)
            )
        }
    }
}