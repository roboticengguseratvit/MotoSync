MotoSync: Android App

The phone app for MotoSync, a smart motorcycle instrument cluster. The app plans a route, follows it, and sends turn-by-turn directions to the cluster over Bluetooth Low Energy (BLE). It also receives the fuel level and battery voltage back from the cluster.

This README covers the Android app only. The cluster firmware (ESP32 DevKit and ESP32-S3 display) and hardware live in other folders of this repository.

What the app does
Searches for a start and a destination (OpenStreetMap search)
Builds a route with the Google Routes API (two-wheeler first, driving as a fallback), and falls back to free OSRM routing if Google isn't available
Shows the route, your position and the destination on a Google Map
Tracks progress along the route, with a large turn banner (arrow, distance to turn, road name, ETA, distance left) and automatic rerouting when you leave the route
Sends navigation, street name, trip info, buzz strength and test-buzz messages to the cluster over BLE
Shows fuel level, range and battery voltage received from the cluster
Demo mode and Simulate drive, so everything can be tested with no cluster and no riding
Offline test, a built-in route that works with no internet
Requirements
Item	What you need
Computer	Windows, macOS or Linux with Android Studio (a current version)
Phone	A real Android phone, Android 8.0 or newer, with Bluetooth LE and Google Play services. The emulator can't test Bluetooth.
Google account	To create a free Google Cloud project and an API key. Billing must be enabled on the project. Check Google's current pricing and set a budget alert.
GitHub	A GitHub account, and access to this repository
1. Download the project

Option A: Git (recommended)

git clone https://github.com/roboticengguseratvit/MotoSync
cd MotoSync

Work on your own branch, never directly on main:

git checkout -b your-name-feature

Option B: ZIP

On the GitHub page, click Code > Download ZIP, unzip it, and open the folder in Android Studio. Use Git if you plan to contribute.

2. Open it in Android Studio
Start Android Studio and choose Open.
Select the MotoSync folder (the one containing settings.gradle.kts).
Wait for the first Gradle sync to finish. This can take a few minutes.
If Android Studio asks to install an SDK platform or tools, accept.
3. Create your Google API key

The app needs a key for the map and for Google routing. Each person should create their own key. Never share keys in chat or commit them.

Go to the Google Cloud Console and create or select a project.
Make sure a billing account is linked to the project.
Under APIs & Services > Library, enable both:
Maps SDK for Android
Routes API
Under APIs & Services > Credentials, click Create credentials > API key.
Open the new key and set:
API restrictions: restrict the key to Maps SDK for Android and Routes API
Application restrictions: None while you are getting started. You can tighten it later.
Under Billing > Budgets & alerts, set a low budget alert.

Changes to a key can take a few minutes to apply.

4. Add your key to the project

The key goes in two private files that are not uploaded to GitHub.

a) local.properties (in the project root, next to settings.gradle.kts)

Android Studio creates it for you with a line starting sdk.dir=. Leave that line alone, and add this at the bottom, with no quotes and no spaces around =:

MAPS_API_KEY=your_key_here

This key is used for the map.

b) Secrets.kt

Go to app/src/main/java/com/example/motosync/.
Copy Secrets.kt.example and rename the copy to Secrets.kt.
Open it and replace PASTE_YOUR_KEY_HERE with your key:
kotlin
package com.example.motosync

object Secrets {
    const val ROUTES_API_KEY = "your_key_here"
}

This key is used for Google routing. If you leave the placeholder, the app still works using the free OSRM routing, and the status line will say so.

Then click Sync Now (or File > Sync Project with Gradle Files).

5. Run the app on your phone
On the phone, open Settings > About phone and tap Build number 7 times to enable Developer options.
In Developer options, turn on USB debugging.
Connect the phone to the computer by USB. Tap Allow on the phone if it asks about USB debugging.
In Android Studio, pick your phone in the device dropdown at the top.
Click the green Run button. The first build takes a few minutes.
Allow Location (and Nearby devices for Bluetooth) when the phone asks.
6. Using the app
Quick check (no internet, no cluster)
Tap Connect (Demo mode is on by default).
Tap Offline test, then Simulate drive.
Watch the arrow, distance and road name change. The Messages (as bytes) card at the bottom shows what would be sent to the cluster.
Real route
Type a start (or leave it empty to use your phone's location) and tap Search start, then tap the right result.
Type a destination, tap Search destination, and tap the right result.
Tap Start. The status line shows which service made the route, for example Route ready (Google, two-wheeler).
Tap Simulate drive to test at your desk (use the speed slider for long routes), or ride with Start set to "my location".
Tap Stop to end navigation.

Tip: include the city in the search, such as Forum Mall, Koramangala, Bengaluru.

Connecting to the real cluster
Switch the toggle from Demo mode to Real Bluetooth.
Switch on Bluetooth and Location on the phone.
Tap Connect. The app searches for a device named MotoSync, connects, and reconnects automatically if the link drops.
Once connected, the fuel and battery cards fill in with values from the cluster, and navigation, street, trip and buzz messages are sent as you drive.
Buzz settings

Use the Handle buzz card to set the vibration strength and to send a test buzz (left, right or U-turn) to the handlebar motors.

Bluetooth messages

The app and the cluster firmware both follow this contract. Don't change it without all three team members agreeing. All multi-byte numbers are sent low byte first.

Service ID: 4d6f746f-5379-6e63-0000-000000000001. The device name is MotoSync.

Message	ID ends with	Direction	Format
Navigation	...0002	Phone to cluster	3 bytes: direction, then distance in metres (2 bytes)
Street name	...0003	Phone to cluster	Up to 20 bytes of plain text
Buzz strength	...0004	Phone to cluster	1 byte: 0 to 100
Test buzz	...0005	Phone to cluster	1 byte: 1 left, 2 right, 3 U-turn
Fuel	...0006	Cluster to phone (notify)	3 bytes: percent (255 = sensor fault), range in km (2 bytes)
Battery	...0007	Cluster to phone (notify)	2 bytes: volts x 10
Alert	...0008	Cluster to phone	1 byte: 1 horn, 2 siren
Trip	...0009	Phone to cluster	6 bytes: ETA in minutes (2 bytes), distance left in metres (4 bytes)

Direction codes: 0 straight, 1 left, 2 right, 3 U-turn, 4 arrived, 5 wrong way, 255 navigation off.

Examples: left turn in 200 m is 01 C8 00. Fuel 65% with 195 km range is 41 C3 00. 12 minutes and 5,200 m left is 0C 00 50 14 00 00.

Project structure

All app code is in app/src/main/java/com/example/motosync/:

File	Purpose
MainActivity.kt	The screen: turn banner, map, route planner, fuel, battery and buzz cards
Navigation.kt	Search, Google Routes and OSRM routing, route tracking, rerouting, GPS
RouteMap.kt	The Google Map with the route line and markers
Protocol.kt	Bluetooth message IDs and the byte encoders and decoders
ClusterLink.kt	The link interface, plus the fake (demo) cluster
BleClusterLink.kt	The real Bluetooth link to the cluster
Secrets.kt.example	Template for your private routing key (copy to Secrets.kt)
Troubleshooting
Problem	Fix
Map is blank or beige with the Google logo	The key isn't accepted for Maps. Check that Maps SDK for Android is enabled, ticked on your key, that MAPS_API_KEY is in local.properties, and that you synced and rebuilt. In Logcat, search Google Android Maps SDK and read the Authorization failure line (never share the key it prints).
Status says OSRM, no Google key set	Secrets.kt is missing or still has the placeholder.
Status says OSRM, Google failed: ...	Read the message. Usually Routes API isn't enabled or ticked on the key, or billing isn't active.
Unresolved reference: Secrets	Copy Secrets.kt.example to Secrets.kt in the same folder.
Search fails or finds nothing	Check the internet connection, add the city name, and wait a moment if you searched many times. The free search servers limit heavy use.
Attribute meta-data#...API_KEY requires a placeholder substitution	MAPS_API_KEY is missing from local.properties, or the project wasn't synced.
Real Bluetooth says MotoSync not found	The cluster isn't powered or advertising yet. Check the device name, and that Bluetooth and Location are on.
Phone doesn't show in Android Studio	Try another USB cable (some only charge), re-allow USB debugging, or reconnect the phone.
Security rules
Never commit Secrets.kt, local.properties or any API key. They are listed in .gitignore. Run git status before each commit and check they aren't in the list.
If a key is ever pasted into a chat, a log or a commit, delete it in the Google Cloud Console and create a new one.
Use your own key, and keep a budget alert on the project.
Contributing
git pull on main to get the latest changes.
Work on your own branch, and commit small, clear changes.
Push the branch and open a pull request on GitHub for a teammate to review.
Don't push straight to main.
