import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


ROOT = Path(__file__).resolve().parents[1]
SCANNER = ROOT / "tools" / "scan_release.py"
KEY = "AIza" + "S" * 35
TOKEN = "ghp_" + "T" * 36


class ReleaseScanTest(unittest.TestCase):
    def setUp(self):
        output = ROOT / "build" / "f3-verification"
        output.mkdir(parents=True, exist_ok=True)
        self.temp = tempfile.TemporaryDirectory(dir=output)
        self.addCleanup(self.temp.cleanup)
        self.directory = Path(self.temp.name)

    def write(self, name, data):
        file = self.directory / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_bytes(data if isinstance(data, bytes) else data.encode("utf-8"))
        return file

    def scan(self, *args):
        result = subprocess.run([sys.executable, str(SCANNER), *map(str, args)],
                                capture_output=True, text=True, check=False)
        for marker in (KEY, TOKEN, str(self.directory), "private-fixture-name"):
            self.assertNotIn(marker, result.stdout + result.stderr)
        self.assertEqual(result.stderr, "")
        return result

    def git(self, *args):
        subprocess.run(["git", "-C", str(self.directory), *map(str, args)],
                       check=True, capture_output=True)

    def firebase_config(self, **extra):
        return json.dumps({
            "project_info": {"project_id": "synthetic-project"},
            "client": [
                {"client_info": {"android_client_info": {"package_name": "example.invalid"}},
                 "api_key": [{"current_key": KEY}]}
            ],
            **extra,
        })

    def test_source_findings_and_redaction(self):
        data = f'"{KEY}"\n"{TOKEN}"\nclient_secret = "' + "S" * 20 + '"'
        file = self.write("private-fixture-name.kt", data)
        result = self.scan("--source", file)
        self.assertEqual(result.returncode, 1)
        for reason in ("GOOGLE_API_KEY_REQUIRES_REVIEW", "GITHUB_TOKEN", "CLIENT_SECRET"):
            self.assertIn(reason, result.stdout)
        self.assertNotIn("S" * 20, result.stdout)

    def test_known_placeholders_are_allowed(self):
        file = self.write("template.kt", 'client_secret = "YOUR_CLIENT_SECRET_HERE"')
        self.assertEqual(self.scan("--source", file).returncode, 0)

    def test_firebase_client_fields_are_public_but_other_fields_are_scanned(self):
        file = self.write("google-services.json", self.firebase_config())
        self.assertEqual(self.scan("--source", file).returncode, 0)
        self.write("google-services.json", self.firebase_config(route_key=KEY, access_token=TOKEN))
        result = self.scan("--source", file)
        self.assertEqual(result.returncode, 1)
        self.assertIn("GOOGLE_API_KEY_REQUIRES_REVIEW", result.stdout)
        self.assertIn("GITHUB_TOKEN", result.stdout)

    def test_non_firebase_context_and_duplicate_fields_are_not_exempt(self):
        ordinary = self.write("other.json", self.firebase_config())
        self.assertEqual(self.scan("--source", ordinary).returncode, 1)
        duplicate = self.write("google-services.json",
                               self.firebase_config()[:-1] + ', "client": []}')
        self.assertEqual(self.scan("--source", duplicate).returncode, 1)

    def test_approval_permits_only_the_identified_google_key(self):
        approval = self.write("approval-list", hashlib.sha256(KEY.encode()).hexdigest() + "\n")
        source = self.write("client.xml", KEY)
        self.assertEqual(self.scan("--source", source, "--approved-key-hashes", approval).returncode, 0)
        self.write("client.xml", KEY + " " + TOKEN)
        result = self.scan("--source", source, "--approved-key-hashes", approval)
        self.assertEqual(result.returncode, 1)
        self.assertIn("GITHUB_TOKEN", result.stdout)
        self.assertNotIn("GOOGLE_API_KEY_REQUIRES_REVIEW", result.stdout)

    def test_apk_members_and_utf16_strings_are_scanned(self):
        artifact = self.directory / "private-fixture-name.apk"
        with zipfile.ZipFile(artifact, "w", compression=zipfile.ZIP_DEFLATED) as package:
            package.writestr("classes.dex", b"dex\x00" + TOKEN.encode() + b"\x00")
            package.writestr("AndroidManifest.xml", KEY.encode("utf-16le"))
        result = self.scan("--artifact", artifact)
        self.assertEqual(result.returncode, 1)
        self.assertIn("member #1: GITHUB_TOKEN", result.stdout)
        self.assertIn("member #2: GOOGLE_API_KEY_REQUIRES_REVIEW", result.stdout)

    def test_nested_archive_is_scanned(self):
        jar = self.directory / "fixture.jar"
        with zipfile.ZipFile(jar, "w") as package:
            package.writestr("marker.txt", TOKEN)
        bundle = self.directory / "fixture.aab"
        with zipfile.ZipFile(bundle, "w") as package:
            package.write(jar, "base/archive.jar")
        result = self.scan("--artifact", bundle)
        self.assertEqual(result.returncode, 1)
        self.assertIn("member #1 member #1: GITHUB_TOKEN", result.stdout)

    def test_scan_failure_is_distinct_from_policy_failure(self):
        broken = self.write("broken.apk", b"not an archive")
        source = self.write("with-secret.kt", TOKEN)
        approval = self.write("approval-list", "malformed")
        self.assertEqual(self.scan("--artifact", broken, "--source", source).returncode, 2)
        self.assertEqual(self.scan("--source", source, "--approved-key-hashes", approval).returncode, 2)
        self.assertEqual(self.scan("--artifact", self.directory / "absent.apk").returncode, 2)

    def test_tracked_app_artifact_detected_without_opening_it(self):
        self.git("init", "--quiet")
        apk = self.write("app/build/private-fixture-name.apk", b"not a zip")
        tool = self.write("build/sec04-tools/tool.jar", TOKEN)
        self.git("add", "--", apk, tool)
        result = self.scan("--repo", self.directory)
        self.assertEqual(result.returncode, 1)
        self.assertIn("TRACKED_ANDROID_ARTIFACT", result.stdout)
        self.assertIn("TRACKED_EXCLUDED_OUTPUT", result.stdout)
        self.assertNotIn("GITHUB_TOKEN", result.stdout)

    def test_scan_uses_index_and_skips_untracked_build_output(self):
        self.git("init", "--quiet")
        source = self.write("source.kt", TOKEN)
        self.git("add", "--", source)
        self.write("source.kt", "working tree no longer contains the staged value")
        self.write("build/f3-verification/ignored.apk", b"not a zip")
        self.write("build/security-rebaseline-archive/archive.txt", TOKEN)
        self.assertEqual(self.scan("--repo", self.directory).returncode, 1)
        self.git("add", "--", source)
        clean = self.scan("--repo", self.directory)
        self.assertEqual(clean.returncode, 0)
        self.assertIn("Findings: 0", clean.stdout)


if __name__ == "__main__":
    unittest.main()
