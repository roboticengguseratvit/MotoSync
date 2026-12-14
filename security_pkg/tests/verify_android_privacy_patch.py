"""Check the exact Android patch base and the applied source structure."""

import argparse
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
BASE = "a5fc4f8061d8436d5c4453c756da773c848e2ba8"
PATCH = ROOT / "docs" / "security" / "patches" / f"android-f3-{BASE[:7]}.patch"
REQUIRED = {
    ("file", "rides.json"),
    ("file", "rides.json.tmp"),
    ("sharedpref", "motosync_prefs.xml"),
    ("sharedpref", "motosync_prefs.xml.bak"),
}
SOURCES = {f"app/src/main/java/com/example/motosync/{name}.kt" for name in
           ("BleClusterLink", "ClusterLink", "MainActivity", "Navigation", "RideStore", "RideTracking")}
CHANGED = SOURCES | {".gitignore", "app/src/main/res/xml/backup_rules.xml",
                     "app/src/main/res/xml/data_extraction_rules.xml"}
CONSOLIDATED = CHANGED | {"app/build.gradle.kts", "app/src/main/java/com/example/motosync/Protocol.kt"}


def check(condition, description):
    if not condition:
        raise SystemExit(f"Failed: {description}")
    print(f"Passed: {description}")


def run_git(tree, *args):
    return subprocess.run(["git", "-C", str(tree), *map(str, args)], capture_output=True)


def exclusions(node):
    return {(child.get("domain"), child.get("path")) for child in node.findall("exclude")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("android_tree", type=Path, help="Isolated Android checkout with the patch applied")
    parser.add_argument("--consolidated", action="store_true", help="Verify the final F1/F2/F3 patch")
    args = parser.parse_args()
    tree = args.android_tree
    patch = PATCH.with_name(f"android-security-{BASE[:7]}.patch") if args.consolidated else PATCH
    expected = CONSOLIDATED if args.consolidated else CHANGED
    head = run_git(tree, "rev-parse", "HEAD")
    check(head.returncode == 0 and head.stdout.decode().strip() == BASE, "exact Android base")
    check(patch.read_bytes().startswith(f"Base-commit: {BASE}\n".encode()), "recorded patch base")
    check(run_git(tree, "apply", "--cached", "--check", patch).returncode == 0, "patch applies to original index")
    check(run_git(tree, "apply", "--reverse", "--check", patch).returncode == 0, "patch matches applied files")
    names = run_git(tree, "apply", "--numstat", patch)
    check(names.returncode == 0 and {line.split("\t")[2] for line in names.stdout.decode().splitlines()} == expected,
          f"only the {len(expected)} intended Android files are patched")

    src = tree / "app" / "src" / "main"
    manifest = ET.parse(src / "AndroidManifest.xml").getroot().find("application")
    android = "{http://schemas.android.com/apk/res/android}"
    check(manifest is not None and manifest.get(android + "fullBackupContent") == "@xml/backup_rules" and
          manifest.get(android + "dataExtractionRules") == "@xml/data_extraction_rules", "manifest rule wiring")
    xml = src / "res" / "xml"
    backup = ET.parse(xml / "backup_rules.xml").getroot()
    rules = ET.parse(xml / "data_extraction_rules.xml").getroot()
    check(backup.tag == "full-backup-content" and exclusions(backup) == REQUIRED, "legacy backup exclusions")
    check(rules.tag == "data-extraction-rules" and exclusions(rules.find("cloud-backup")) == REQUIRED,
          "cloud backup exclusions")
    check(exclusions(rules.find("device-transfer")) == REQUIRED, "device-transfer exclusions")

    sources = src / "java" / "com" / "example" / "motosync"
    links = [(sources / name).read_text(encoding="utf-8") for name in ("BleClusterLink.kt", "ClusterLink.kt")]
    check(all("Protocol.toHex(" not in link and "diagnostics.summary()" in link for link in links),
          "real and demo diagnostic call sites use metadata")
    kotlin = [file.read_text(encoding="utf-8") for file in sources.glob("*.kt")]
    check(sum(text.count('"saved_rides"') for text in kotlin) == 1 and
          any('remove("saved_rides").commit()' in text for text in kotlin), "legacy preferences are removal-only")
    tracking = (sources / "RideTracking.kt").read_text(encoding="utf-8").partition("fun finish(): RideSummary?")[2]
    check(all(operation in tracking.split("// ---------------- Formatting")[0]
              for operation in ("track = track.toList()", "_track.clear()", "anchor = null", "recent.clear()")),
          "completed recorder buffer is released")
    apk = "app/build/outputs/apk/debug/app-debug.apk"
    check(run_git(tree, "ls-files", "--error-unmatch", apk).returncode == 0 and
          not (tree / apk).exists(), "tracked APK identified without materializing it")
    if args.consolidated:
        protocol_path = "app/src/main/java/com/example/motosync/Protocol.kt"
        base_protocol = run_git(tree, "show", f"{BASE}:{protocol_path}")
        protocol = (sources / "Protocol.kt").read_text(encoding="utf-8")
        uuids = r'^    val [A-Z_]+: UUID = UUID\.fromString\("[0-9a-f-]+"\)$'
        check(base_protocol.returncode == 0 and
              len(re.findall(uuids, protocol, re.MULTILINE)) == 9 and
              re.findall(uuids, protocol, re.MULTILINE) ==
              re.findall(uuids, base_protocol.stdout.decode().replace("\r\n", "\n"), re.MULTILINE),
              "existing GATT UUIDs preserved")
        check(all(name in protocol for name in ("isNavigationDirection(direction)", "isTestBuzzCode(which)",
                                                "encodeLegacyStreet(name)")) and
              all("validatedNavigation(" in link and "validatedTestBuzz(" in link for link in links),
              "typed command checks and safe UTF-8 encoding wired")
        real = links[0]
        check(real.index("val rejection = BlePayloadValidation.validate(kind, bytes)") <
              real.index("if (rejection != BlePayloadError.None) return") <
              real.index("enqueue {", real.index("val rejection = BlePayloadValidation.validate(kind, bytes)")),
              "outbound validation gates enqueue")
        check(real.count("override fun onCharacteristicChanged(") == 2 and
              real.count("main.post { handleNotification(g, id, value) }") == 2 and
              all(name in real for name in ("if (g !== gatt || !connected) return",
                                            "val value = c.value?.copyOf() ?: return",
                                            "freshness.receive(connection, kind, value, SystemClock.elapsedRealtime())")),
              "both notification overloads use the same F2 gate and copy the legacy mutable value")
        activity = (sources / "MainActivity.kt").read_text(encoding="utf-8")
        check(real.count("        clearTelemetry()") == 2 and
              "telemetryConnection?.let { freshness.disconnect(it) }" in real and
              "main.postDelayed(telemetryExpiry" in real and
              "Lifecycle.Event.ON_RESUME) ble.refreshTelemetry()" in activity,
              "disconnect, scheduled expiry and foreground refresh wired")
        check(activity.count("ble.disconnect()") == 1 and
              "onDispose { lifecycle?.removeObserver(observer) }" in activity and
              "gps.stop()\n            ble.disconnect()" in activity,
              "one screen-disposal disconnection and independent observer cleanup")
        check(all(name in real for name in ("reconnectSettings.rememberStreet(bytes)",
                                            "reconnectSettings.rememberStrength(bytes)",
                                            "reconnectSettings.streetForReconnect()",
                                            "reconnectSettings.strengthForReconnect()",
                                            "if (percent !in 0..100)")) and
              "lastStreet = name" not in real and "lastBuzz = percent" not in real and
              "(BlePayloadValidation.validate(BlePayloadKind.Street, street) == BlePayloadError.None)" in activity,
              "validated canonical bytes are cached and invalid street cannot update the screen deduplicator")
        gradle = (tree / "app" / "build.gradle.kts").read_text(encoding="utf-8")
        check(all(name in gradle for name in ("motosyncFuelFreshnessMs", "motosyncBatteryFreshnessMs",
                                              "buildConfig = true", "orNull ?: return 3_000L",
                                              "takeIf { it > 0 }")),
              "independent positive telemetry deadlines with provisional defaults")
        activity_path = (sources / "MainActivity.kt").relative_to(tree).as_posix()
        base_activity = run_git(tree, "show", f"{BASE}:{activity_path}").stdout.decode().replace("\r\n", "\n")
        group_ride = "fun GroupRideCard("
        check(group_ride in base_activity and group_ride in activity and
              activity.split(group_ride, 1)[1] == base_activity.split(group_ride, 1)[1] and
              "GroupRideCard(recorder, rides, riderName)" in activity,
              "group-ride UI and Firestore synchronization remain unchanged")


if __name__ == "__main__":
    main()
