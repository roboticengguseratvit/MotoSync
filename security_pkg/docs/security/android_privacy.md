# F3 Android privacy

For final integration, use the consolidated F1/F2/F3 patch and its instructions. This page records the F3 review and original privacy patch. [Consolidated Android integration](android_integration.md)

## Source review

The integration patch targets Android commit `a5fc4f8061d8436d5c4453c756da773c848e2ba8`. The original SEC-01 audit remains pinned to `7c669ad10e2320a89c30153a9535c22bd26370d5`. The latest tree was reviewed through a separate, filtered checkout. The tracked debug APK was identified by its Git path and its contents were outside this review. [Latest Android source](https://github.com/roboticengguseratvit/motosync/tree/a5fc4f8061d8436d5c4453c756da773c848e2ba8) · [SEC-01 evidence](audit_summary.md)

| Boundary | Latest source evidence |
| --- | --- |
| Maps and Routes credentials | Gradle still injects the local Maps key into the manifest. `Navigation.kt` reads a separate Routes key from the ignored Kotlin file and uses it in request headers. These input files remain ignored. The resulting APK can embed client values, and the latest tree still tracks `app/build/outputs/apk/debug/app-debug.apk`. No credential restriction or validity was verified. |
| Firebase and group rides | The Google Services plugin and Firestore were added alongside client configuration. The observed active-room writer sends a rider name, distance, speed and update time under a device identifier. Its saved-ride fallback uses distance and average speed. The writer does not send the route track in the inspected payload. Cloud access rules and retention were outside this review. |
| Local history and backup | The primary `rides.json` and the duplicate `saved_rides` preferences entry still receive writes. Existing delete/reset controls change only the primary store. Backup and transfer rules already exclude the primary file. The temporary file and legacy preferences were omitted. |
| Diagnostics | Both real and demo BLE links still render raw bytes. The network helper also forwarded free-form provider error text to callers. A provider response can contain sensitive values. This review used no live requests. |

## Prepared integration

The [Android source patch](patches/android-f3-a5fc4f8.patch) changes nine paths. Apply it to the exact base on an authorized integration branch.

| Paths | Purpose |
| --- | --- |
| `RideStore.kt`, `RideTracking.kt`, `MainActivity.kt` | Keep the existing private JSON file and one live summary view. Remove the duplicate preferences writer and retire the legacy key with a synchronous commit. Clean up temporary copies before mutation, atomically replace the JSON, and update displayed history only after success. Release the recording buffer after finishing and clear the matching in-memory summary on deletion. Storage failures use generic messages. |
| `BleClusterLink.kt`, `ClusterLink.kt` | Reuse F1 types and show direction, category, length, and local acceptance/rejection. The history holds eight events and counters saturate at 65,535. Outbound acceptance means accepted by the local path or demo. |
| `Navigation.kt` | Use numeric HTTP status in place of arbitrary provider error text. Requests, routing and fallback remain as before. |
| `backup_rules.xml`, `data_extraction_rules.xml` | Exclude the primary and staging file, plus the legacy preferences file and its backup. Android backup rules operate at file granularity, so other entries in the shared preferences file are excluded as well. [Android backup rules](https://developer.android.com/identity/data/autobackup) |
| `.gitignore` | Ignore future APK and AAB files. Removing a previously tracked APK requires a separate index change. |

During upgrade, the primary file is authoritative. The legacy preferences copy can contain previously deleted rides. When only the legacy copy exists, those records are not imported. On a failed storage operation, keep the last accepted snapshot and retry cleanup on the next startup or mutation. A confirmed reset writes an empty primary list. Local deletion covers the app-managed stores and in-memory history. Intentionally shared Firestore data, earlier external backups, and physical flash erasure are outside local deletion.

Integration requires copying `kotlin/privacy/{RideHistory.kt,BleDiagnostics.kt}` and `kotlin/validation/BlePayloadValidation.kt` into Android's `app/src/main/java/motosync/security/`. The patch uses the app's existing JSON, Compose, BLE and Firebase dependencies. The pinned project specifies Gradle 9.6.0, AGP 9.5.2, Kotlin 2.2.10, Gradle daemon JDK 25, and Android compile/target SDK 37 with minimum API 26. The host tests use Kotlin 2.2.10 and JDK 17. The Android toolchain and authorized test devices are needed for the framework checks.

From the MotoSync security checkout, set `$android` to the authorized Android integration checkout, then use:

~~~powershell
$patch = (Resolve-Path docs/security/patches/android-f3-a5fc4f8.patch).Path
if ((git -C $android rev-parse HEAD) -ne 'a5fc4f8061d8436d5c4453c756da773c848e2ba8') {
    throw 'Unexpected Android patch base'
}
git -C $android apply --check $patch
if ($LASTEXITCODE -ne 0) { throw 'Android patch preflight failed' }
git -C $android apply $patch
if ($LASTEXITCODE -ne 0) { throw 'Android patch application failed' }
$destination = Join-Path $android app/src/main/java/motosync/security
New-Item -ItemType Directory -Force -Path $destination | Out-Null
Copy-Item -LiteralPath kotlin/privacy/RideHistory.kt,kotlin/privacy/BleDiagnostics.kt,kotlin/validation/BlePayloadValidation.kt `
    -Destination $destination
git -C $android rm --cached -- app/build/outputs/apk/debug/app-debug.apk
~~~

The APK index removal and release scan are integration steps. The source patch contains no APK payload or client configuration.

## Credential release gate

Run `python tools/scan_release.py --repo <android-checkout> --artifact <locally-built-apk-or-aab>` after staging release source. Use `--source` to inspect an explicit file on disk. The scanner reads the Git index and explicitly requested files. Untracked local tools, build outputs and historical archives are outside the index scan. Tracked Android packages and excluded output paths fail the gate without opening their contents. The artifact scanner reads ZIP-based APK, AAB, JAR and ZIP containers, including one nested layer, with size and entry budgets. It scans recognizable patterns, including ASCII and UTF-16 text in binary members. Obfuscated or unknown credential formats still need review. Reports use ordinal locations and reason codes. Exit 0 is clear, 1 indicates a policy finding, and 2 means the scan was incomplete.

- Server credentials, signing keys and confidential tokens must stay outside the client and Git. The owner must review previously distributed builds, revoke or rotate exposed keys as appropriate, and privately record remediation and restriction evidence.
- Firebase API-key fields in recognized Android client configuration are public configuration. A Google key shape elsewhere requires review. Use a private `--approved-key-hashes` file of SHA-256 digests only after the owner confirms the specific client key's intended distribution, API restrictions, and app/signing restrictions. Compiled resources can require this approval where source context is missing. The allowlist cannot bypass confidential token or tracked-artifact findings. [Firebase API key guidance](https://firebase.google.com/docs/projects/api-keys)
- Validate the applicable Android restrictions for the Maps SDK, Places and Routes endpoints. Keep confidential web-service credentials on a trusted server if the endpoint cannot enforce suitable client restrictions. Owner approval and a clean scan of the intended release artifact are required before distribution. [Google Maps Platform credential guidance](https://developers.google.com/maps/api-security-best-practices#secure-direct-mobile-web-service-calls)

Host verification covers the storage policy, JVM atomic replacement, diagnostic output and static patch structure. Android verification still needs an upgrade with duplicate data, single and complete deletion across restart, storage failures, backup and device transfer, and debug/release BLE diagnostics with authorized synthetic data. [Verification matrix](verification_matrix.md#f3-host-evidence)
