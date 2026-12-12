# MotoSync — Master Configuration & Setup Checklist

Here is the complete, comprehensive checklist of everything required to run, test, and deploy MotoSync across Google Cloud, Firebase, and Android permissions.

---

## 1. Google Cloud & Maps API Key
Ensure your Google Cloud Console project has your API key created and configured with these exact settings:

### Enabled APIs:
- [ ] **Maps SDK for Android**
- [ ] **Routes API**
- [ ] **Places API (New)**
- [ ] **Geocoding API**

### API Key Placement:
- [ ] **[Secrets.kt](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/java/com/example/motosync/Secrets.kt)**:
  ```kotlin
  object Secrets {
      const val ROUTES_API_KEY = "YOUR_API_KEY_HERE"
  }
  ```
- [ ] **[local.properties](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/local.properties)**:
  ```properties
  MAPS_API_KEY=YOUR_API_KEY_HERE
  ```

---

## 2. Firebase Firestore (Group Room Sync)
Ensure Firebase is properly provisioned for cloud room syncing:

- [ ] **Android Package Name**: Registered in Firebase Console as `com.example.motosync`.
- [ ] **Configuration File**: **`google-services.json`** downloaded from Firebase Console and placed in your project root at `app/google-services.json`.
- [ ] **Firestore Database Rules**: Published in Firebase Console > Firestore Database > Rules:
  ```firestore
  rules_version = '2';
  service cloud.firestore {
    match /databases/{database}/documents {
      match /{document=**} {
        allow read, write: if true;
      }
    }
  }
  ```

---

## 3. Android Manifest Permissions (`AndroidManifest.xml`)
Ensure [AndroidManifest.xml](file:///C:/Users/HP/AndroidStudioProjects/MotoSync/app/src/main/AndroidManifest.xml) declares all required runtime permissions:
- [ ] `<uses-permission android:name="android.permission.INTERNET" />`
- [ ] `<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />`
- [ ] `<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />`
- [ ] `<uses-permission android:name="android.permission.BLUETOOTH_SCAN" />`
- [ ] `<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />`

---

## 4. Testing Modes
- [ ] **Standalone GPS Tracking**: Works on any physical phone with location permission and GPS enabled.
- [ ] **Demo Mode (`FakeClusterLink`)**: Switch to *Demo mode* in the app to test BLE communication, fuel/battery telemetry, and navigation bytes without needing physical ESP32 hardware or a second phone.
- [ ] **Cloud Group Rides**: Enter a shared Room Code (e.g. `MOTO42`) across two devices to sync live speed and distance via Firebase Firestore.
