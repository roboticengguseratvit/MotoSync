# Android integration guide

Use the single consolidated F1/F2/F3 patch on Android commit `a5fc4f8061d8436d5c4453c756da773c848e2ba8`. The patch includes the previous F3 work. Apply it directly to the pinned team source. [Pinned Android source](https://github.com/roboticengguseratvit/motosync/tree/a5fc4f8061d8436d5c4453c756da773c848e2ba8)

| Paths | Changes |
| --- | --- |
| `Protocol.kt`, `BleClusterLink.kt`, `ClusterLink.kt` | Check typed commands before narrowing and encode complete UTF-8 street text. Update reconnect bytes only after validation, including explicit empty street clears and clearing the street cache on navigation stop. Both notification callback overloads enter the same F2 gate on the main thread. The legacy overload copies the mutable characteristic value. |
| `BleClusterLink.kt`, `MainActivity.kt`, `app/build.gradle.kts` | Separate positive fuel and battery deadlines. Invalidate on disconnect, poll at the next expiry and recheck elapsed time on foreground resume. The observer only unregisters itself, leaving disconnection with the existing screen disposal effect. |
| `RideStore.kt`, `RideTracking.kt`, `MainActivity.kt`, backup XML rules | Keep the private JSON history authoritative, retire the duplicate preferences data, commit deletes atomically, and exclude history and temporary copies from backup and transfer. The upgrade policy remains an explicit product release gate. |
| `Navigation.kt`, `.gitignore` | Redact provider failure text and exclude future APK/AAB artifacts. Remove the formerly tracked APK from the index separately. |

UUIDs, payload fields, navigation algorithms, dashboard and Firestore group-ride synchronization remain unchanged. The group-ride fallback still reads the latest available local ride summary. F4 deployment remains blocked. The original app discovers services and attempts CCCD writes immediately, and its callback advances the queue without a bond-completion or security-error retry path. Verify the OS pairing and retry behaviour on the selected phones before preparing a conditional native bonding patch. [F4 decision](ble_device_access.md#pinned-firmware-feasibility)

## Ride-history upgrade decision

The pinned source writes duplicate records to private JSON and the shared preference entry `saved_rides`. Deletion updates JSON only. Neither store records tombstones or per-record migration provenance. A preferences-only ride could be legitimate, evicted, unsaved in JSON, or previously deleted. An older duplicate may also retain a more detailed track. Copying preferences-only rows can restore deleted rides.

The candidate keeps the privacy-first policy. It uses JSON as authoritative and removes the legacy entry, which can drop legitimate preferences-only rides and any track detail available only there. Invalid JSON can leave the history unavailable instead of loading a partial list. The team must approve and communicate those consequences before enabling upgrade in a release. A supported alternative is an upgrade after validated deletion provenance becomes available. For an environment with unclear history, defer installing the candidate. A wholesale merge or export of the legacy list could disclose or restore deleted records. Existing cloud records and prior backups have separate retention.

The backup exclusion is already scoped to two ride-history files and the specific legacy preference file plus its backup copy. Android excludes a preference file as a unit, so it also excludes unrelated settings and device ID in that same file. Narrowing it to the legacy entry requires changing storage or implementing backup filtering. Keep the whole-file exclusions for the supported upgrade paths. [Legacy stores and backup](android_privacy.md) · [Android backup rules](https://developer.android.com/identity/data/autobackup)

## Apply on the integration branch

Set `$android` to the authorized clean Android checkout. Run from the package root:

~~~powershell
$patch = (Resolve-Path docs/security/patches/android-security-a5fc4f8.patch).Path
if ((git -C $android rev-parse HEAD) -ne 'a5fc4f8061d8436d5c4453c756da773c848e2ba8') {
    throw 'Unexpected Android patch base'
}
git -C $android apply --check $patch
if ($LASTEXITCODE -ne 0) { throw 'Patch preflight failed' }
git -C $android apply $patch
if ($LASTEXITCODE -ne 0) { throw 'Patch application failed' }
$destination = Join-Path $android app/src/main/java/motosync/security
New-Item -ItemType Directory -Force -Path $destination | Out-Null
Copy-Item -LiteralPath kotlin/validation/BlePayloadValidation.kt,kotlin/validation/ReconnectSettings.kt,kotlin/freshness/CommunicationFreshness.kt,kotlin/privacy/BleDiagnostics.kt,kotlin/privacy/RideHistory.kt -Destination $destination
git -C $android rm --cached -- app/build/outputs/apk/debug/app-debug.apk
if ($LASTEXITCODE -ne 0) { throw 'Tracked APK removal failed' }
~~~

Gradle properties `motosyncFuelFreshnessMs` and `motosyncBatteryFreshnessMs` each default to 3,000 ms for integration testing. Explicit overrides must be positive integer milliseconds. Approve deployment values using measured cadence and device behaviour. The pinned project declares Gradle 9.6.0, AGP 9.5.2, Kotlin 2.2.10, daemon JDK 25 and compile/target SDK 37, with minSdk 26. Use the authorized Android SDK and existing Firebase setup. Check Android 26–30 Bluetooth permissions in the merged manifest, as well as both Android notification API paths.

## Host checks

The Python scanner and tests use the standard library. Before removing the APK from the index, the optional static verifier can check the applied patch in a sparse source-only review checkout where the tracked APK is unmaterialized:

~~~powershell
python -B -m unittest discover -s tests -p test_release_scan.py -v
python -B tests/verify_android_privacy_patch.py $android --consolidated
~~~

Use Kotlin 2.2.10 and a JDK 17 host. Set `$compilerDir` to the standalone `kotlinc` directory and `$jdkDir` to the JDK root. Run from the package root:

~~~powershell
$java = Join-Path $jdkDir bin/java.exe
$stdlib = Join-Path $compilerDir lib/kotlin-stdlib.jar
$out = 'build/security-final-kotlin'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$sources = @(Get-ChildItem kotlin -Recurse -Filter '*.kt' | ForEach-Object FullName)
$tests = @(Get-ChildItem tests/kotlin -Filter '*.kt' | ForEach-Object FullName)
$protocol = Join-Path $android app/src/main/java/com/example/motosync/Protocol.kt
& $java -cp "$compilerDir/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler `
    -no-stdlib -no-reflect -classpath $stdlib -jvm-target 17 -d "$out/security-tests.jar" @sources @tests $protocol
if ($LASTEXITCODE -ne 0) { throw 'Kotlin host compilation failed' }
$classpath = "$out/security-tests.jar;$stdlib"
& $java -cp $classpath motosync.security.BlePayloadValidationTestKt tests/fixtures/ble_payloads.tsv "$out/ble-decisions.txt"
if ($LASTEXITCODE -ne 0) { throw 'Validation tests failed' }
& $java -cp $classpath motosync.security.BlePayloadValidationTestKt tests/fixtures/pinned_ble_payloads.tsv "$out/pinned-ble-decisions.txt"
if ($LASTEXITCODE -ne 0) { throw 'Pinned BLE tests failed' }
& $java -cp $classpath motosync.security.CommunicationFreshnessTestKt tests/fixtures/ble_freshness.tsv "$out/freshness-decisions.txt"
if ($LASTEXITCODE -ne 0) { throw 'Freshness tests failed' }
& $java -cp $classpath motosync.security.AndroidPrivacyTestKt $out
if ($LASTEXITCODE -ne 0) { throw 'Privacy tests failed' }
& $java -cp $classpath motosync.security.AndroidProtocolPatchTestKt
if ($LASTEXITCODE -ne 0) { throw 'Patched protocol tests failed' }
~~~

## Device and release acceptance checklist

- [ ] Build with the pinned Android toolchain. Verify native pairing and protected GATT resumption with the supported phones and deployed firmware.
- [ ] Check valid navigation and haptics, street truncation, fresh telemetry, malformed and retired notifications, disconnect, expiry with no traffic, and foreground resume after sleep.
- [ ] Obtain the product decision for legacy-only rides before deploying to upgraded installs. Verify duplicate cleanup, corrupted JSON behaviour, single and all-record deletion across restart, and backup and device-transfer exclusions. Verify the group-ride fallback when no authoritative ride is available.
- [ ] Check real and demo diagnostics on device and verify that provider failures and BLE logs do not show private content.
- [ ] Obtain owner evidence for review, rotation or revocation of prior exposure and applicable restrictions. Scan the approved Git index and the exact artifact before distribution. Run `python tools/scan_release.py --repo <android-checkout> --artifact <apk-or-aab>`. Use a private approved-key hash list only after owner review. Firebase client configuration is handled separately from confidential tokens.

The source patch and JVM components were verified on the host. Android framework compilation, system backup/restore, live BLE, and credential restriction checks remain device or owner work.
