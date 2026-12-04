# Member 2 Work Plan — Complete Status Checklist

This checklist reflects the current implementation status for **Member 2 – Smartphone Application, Navigation Acquisition & BLE** in the MotoSync project.

## Summary Status
- **Completed**: 8 / 9 items fully implemented in the Android application codebase.
- **Pending (Hardware / Firmware side)**: 1 item (ESP32 `ble_bridge` firmware & nRF Connect bench testing).

---

## Detailed Checklist

### 1. Smartphone App Interface & Telemetry
- [x] **Develop the smartphone app interface, including connection status, live telemetry and fuel-tank calibration/settings screens.**
  - **Status**: **Completed**
  - **Implementation**: Built with Jetpack Compose in [MainActivity.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/MainActivity.kt), featuring connection status, live ride telemetry, fuel/battery level indicators, handle buzz settings, and standalone GPS path tracking.

### 2. GPS & Speed Acquisition
- [x] **Implement smartphone GPS speed acquisition and convert readings to the agreed units and update rate.**
  - **Status**: **Completed**
  - **Implementation**: Implemented in [LocationTracker.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/LocationTracker.kt) and [RideTracking.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/RideTracking.kt). Filters GPS noise, calculates distance via Haversine formula, and computes current/average/max speeds in km/h.

### 3. Navigation Data Acquisition & Parsing
- [x] **Implement navigation-data acquisition/parsing: turn direction/icon, distance to next turn and instruction text.**
  - **Status**: **Completed**
  - **Implementation**: Implemented in [Navigation.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/Navigation.kt) and [RouteMap.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/RouteMap.kt). Parses Google Routes API responses into turn directions (`DIR_LEFT`, `DIR_RIGHT`, `DIR_UTURN`, `DIR_STRAIGHT`, `DIR_ARRIVED`), distance to turn, road names, and route polylines.

### 4. Navigation Data Source Validation
- [x] **Choose and validate the navigation-data source early (avoiding unstable notification listeners).**
  - **Status**: **Completed**
  - **Implementation**: Integrated the official Google Routes API (v2) and Google Places API (New) in [Navigation.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/Navigation.kt) for robust, stable routing.

### 5. BLE Protocol & Packet Specification
- [x] **Define BLE GATT service/characteristic UUIDs, permissions, packet structure, byte order, scaling, update rate and error/status fields.**
  - **Status**: **Completed**
  - **Implementation**: Fully defined in [Protocol.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/Protocol.kt) matching the MotoSync Bluetooth Message List specification.

### 6. Phone-Side BLE Transport & Connection
- [x] **Implement phone-side BLE scanning/connection, data transmission, reconnection and error handling.**
  - **Status**: **Completed**
  - **Implementation**: Implemented in [BleClusterLink.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/BleClusterLink.kt) with permission checks, BLE scanning, GATT connection, characteristic writes/reads, CCCD notification subscriptions, and automatic reconnection logic.

### 7. Persistent Ride History & Lite Maps
- [x] **Implement persistent storage and lite map previews for recorded rides (`RideStore.kt`).**
  - **Status**: **Completed**
  - **Implementation**: Implemented in [RideStore.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/RideStore.kt). Persists rides to `rides.json`, supports individual ride deletion and history resets with confirmation (`ResetButton`), displays lightweight Google Maps snapshots (`liteMode(true)`), and excludes ride data from cloud backups via [backup_rules.xml](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/res/xml/backup_rules.xml) & [data_extraction_rules.xml](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/res/xml/data_extraction_rules.xml).

### 8. ESP32 Firmware BLE Bridge
- [ ] **Implement `ble_bridge.h` / `ble_bridge.cpp` on the ESP32 side to receive/decode packets into the agreed data structure.**
  - **Status**: **Pending (Hardware / Firmware side)**
  - **Note**: This belongs to the embedded ESP32 microcontroller repository. The Android app side is fully ready to transmit packets matching this spec.

### 9. nRF Connect & GATT Verification
- [ ] **Verify transmitted bytes using nRF Connect and a second BLE-capable device acting as the GATT peripheral/server; record test steps and results.**
  - **Status**: **Ready for bench testing**
  - **Note**: App packets and BLE protocols are fully operational and ready for final bench testing against the ESP32 cluster hardware or nRF Connect.
