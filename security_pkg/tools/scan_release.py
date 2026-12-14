"""Inspect a Git index and explicitly selected source or release artifacts."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import zipfile
import zlib


ARCHIVES = {".apk", ".aab", ".zip", ".jar"}
GENERATED_ANDROID = {".apk", ".aab"}
PRIVATE_FILES = {".env", "local.properties", "secrets.kt", "keystore.properties"}
EXCLUDED_DIRS = {
    "build", "out", ".gradle", "__pycache__", ".motosync-migration-backup",
    "security-rebaseline-archive", "sec04-tools",
}
MAX_ENTRY = 32 * 1024**2
MAX_ARCHIVE = 512 * 1024**2
MAX_ENTRIES = 8_192
PACKAGE_ERRORS = (OSError, ValueError, EOFError, RuntimeError, NotImplementedError, zipfile.BadZipFile, zlib.error)

KEY = re.compile(rb"(?<![A-Za-z0-9_-])AIza[A-Za-z0-9_-]{35}(?![A-Za-z0-9_-])")
SECRET_PATTERNS = {
    "PRIVATE_KEY": re.compile(rb"-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----"),
    "GITHUB_TOKEN": re.compile(rb"(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,})"),
    "SLACK_TOKEN": re.compile(rb"xox[baprs]-[A-Za-z0-9-]{15,}"),
    "CLIENT_SECRET": re.compile(
        rb"""(?i)(?<![\w-])(?:client[_-]?secret|aws_secret_access_key|firebase[_-]?database[_-]?secret|refresh[_-]?token)["']?\s*[:=]\s*["']?([a-z0-9_+/=-]{16,})"""
    ),
}
PLACEHOLDERS = {b"paste_your_key_here", b"your_client_secret_here", b"your_secret_here"}
WIDE_TEXT = (
    re.compile(rb"(?:[\x20-\x7e]\x00){8,}"),
    re.compile(rb"(?:\x00[\x20-\x7e]){8,}"),
)


class ScanError(Exception):
    """A requested item was not completely inspected."""


def unique_json(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError
    return result


def firebase_text(data):
    """Remove public Google client keys only from recognized Firebase fields."""
    try:
        doc = json.loads(data, object_pairs_hook=unique_json)
    except (ValueError, RecursionError):
        return data
    if not isinstance(doc, dict) or not isinstance(doc.get("project_info"), dict):
        return data
    clients = doc.get("client")
    if not isinstance(clients, list):
        return data
    for client in clients:
        if not isinstance(client, dict):
            continue
        info = client.get("client_info")
        platform = info.get("android_client_info") if isinstance(info, dict) else None
        if not isinstance(platform, dict) or not isinstance(platform.get("package_name"), str):
            continue
        keys = client.get("api_key")
        if not isinstance(keys, list):
            continue
        for entry in keys:
            key = entry.get("current_key") if isinstance(entry, dict) else None
            if isinstance(key, str) and KEY.fullmatch(key.encode("ascii", errors="replace")):
                entry["current_key"] = ""
    return json.dumps(doc, ensure_ascii=True).encode("ascii")


def detect(data, approved, firebase=False):
    findings = set()
    if firebase:
        data = firebase_text(data)
    views = [data]
    if b"\x00" in data:
        for pattern in WIDE_TEXT:
            views.append(b"\n".join(m.group().replace(b"\x00", b"") for m in pattern.finditer(data)))
    for view in views:
        for reason, pattern in SECRET_PATTERNS.items():
            for match in pattern.finditer(view):
                if not match.lastindex or match[1].lower() not in PLACEHOLDERS:
                    findings.add(reason)
                    break
        for match in KEY.finditer(view):
            if hashlib.sha256(match[0]).hexdigest() not in approved:
                findings.add("GOOGLE_API_KEY_REQUIRES_REVIEW")
                break
    return findings


def read_limited(stream, limit):
    data = stream.read(limit + 1)
    if len(data) > limit:
        raise ScanError
    return data


class Scanner:
    def __init__(self, approved):
        self.approved = approved
        self.findings = 0
        self.errors = 0

    def report(self, location, reasons):
        for reason in sorted(reasons):
            print(f"{location}: {reason}")
            self.findings += 1

    def incomplete(self, location):
        print(f"{location}: SCAN_INCOMPLETE")
        self.errors += 1

    def scan_bytes(self, data, location, name):
        self.report(location, detect(data, self.approved, name.lower() == "google-services.json"))

    def scan_archive(self, archive, location, budget, depth=0):
        with zipfile.ZipFile(archive) as package:
            entries = package.infolist()
            budget[0] -= len(entries)
            if budget[0] < 0:
                raise ScanError
            for index, entry in enumerate(entries, 1):
                if entry.is_dir():
                    continue
                item = f"{location} member #{index}"
                try:
                    if entry.file_size > min(MAX_ENTRY, budget[1]):
                        raise ScanError
                    with package.open(entry) as stream:
                        data = read_limited(stream, min(MAX_ENTRY, budget[1]))
                    budget[1] -= len(data)
                    name = PurePosixPath(entry.filename).name
                    self.scan_bytes(data, item, name)
                    if PurePosixPath(name).suffix.lower() in ARCHIVES or data.startswith(b"PK\x03\x04"):
                        if depth != 0:
                            raise ScanError
                        self.scan_archive(io.BytesIO(data), item, budget, depth + 1)
                except PACKAGE_ERRORS + (ScanError,):
                    self.incomplete(item)

    def scan_file(self, path, location, artifact):
        try:
            if artifact:
                if path.suffix.lower() not in ARCHIVES or path.stat().st_size > MAX_ARCHIVE:
                    raise ScanError
                self.scan_archive(path, location, [MAX_ENTRIES, MAX_ARCHIVE])
            else:
                with path.open("rb") as stream:
                    self.scan_bytes(read_limited(stream, MAX_ENTRY), location, path.name)
        except PACKAGE_ERRORS + (ScanError,):
            self.incomplete(location)

    def scan_index(self, repo):
        def git(*args):
            result = subprocess.run(
                ["git", "-C", str(repo), *args], capture_output=True, check=True,
                env={**os.environ, "GIT_NO_LAZY_FETCH": "1", "GIT_TERMINAL_PROMPT": "0"},
            )
            return result.stdout

        try:
            entries = git("ls-files", "--stage", "-z").split(b"\0")
        except (OSError, subprocess.CalledProcessError):
            self.incomplete("Git index")
            return
        for number, entry in enumerate(entries, 1):
            if not entry:
                continue
            location = f"index #{number}"
            metadata, name_bytes = entry.split(b"\t", 1)
            mode, oid, stage = metadata.decode("ascii").split()
            name = PurePosixPath(os.fsdecode(name_bytes))
            suffix = name.suffix.lower()
            if suffix in GENERATED_ANDROID:
                self.report(location, {"TRACKED_ANDROID_ARTIFACT"})
                continue
            if any(part.lower() in EXCLUDED_DIRS for part in name.parts[:-1]):
                self.report(location, {"TRACKED_EXCLUDED_OUTPUT"})
                continue
            if name.name.lower() in PRIVATE_FILES or suffix in {".jks", ".keystore", ".p12", ".pfx"}:
                self.report(location, {"TRACKED_PRIVATE_FILE"})
                continue
            if mode == "160000":  # Submodule contents require a separate scan.
                continue
            if stage != "0":
                self.incomplete(location)
                continue
            try:
                if int(git("cat-file", "-s", oid)) > MAX_ENTRY:
                    raise ScanError
                data = git("cat-file", "blob", oid)
                self.scan_bytes(data, location, name.name)
                if suffix in ARCHIVES:
                    self.scan_archive(io.BytesIO(data), location, [MAX_ENTRIES, MAX_ARCHIVE])
            except PACKAGE_ERRORS + (subprocess.CalledProcessError, ScanError):
                self.incomplete(location)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, help="Git index to scan (default: current repository)")
    parser.add_argument("--source", type=Path, action="append", default=[], help="Additional source file")
    parser.add_argument("--artifact", type=Path, action="append", default=[], help="APK, AAB, ZIP or JAR")
    parser.add_argument("--approved-key-hashes", type=Path, help="File of owner-approved Google key SHA-256 digests")
    args = parser.parse_args()
    approved = set()
    if args.approved_key_hashes:
        try:
            with args.approved_key_hashes.open("rb") as stream:
                approved = set(read_limited(stream, 64 * 1024).decode("ascii").split())
            if any(not re.fullmatch(r"[a-fA-F0-9]{64}", digest) for digest in approved):
                raise ScanError
            approved = {digest.lower() for digest in approved}
        except (OSError, ValueError, ScanError):
            print("Approval list: SCAN_INCOMPLETE")
            return 2
    scanner = Scanner(approved)
    if args.repo is not None or not (args.source or args.artifact):
        scanner.scan_index(args.repo if args.repo is not None else Path.cwd())
    for index, path in enumerate(args.source, 1):
        scanner.scan_file(path, f"source #{index}", artifact=False)
    for index, path in enumerate(args.artifact, 1):
        scanner.scan_file(path, f"artifact #{index}", artifact=True)
    print(f"Findings: {scanner.findings}. Incomplete items: {scanner.errors}.")
    return 2 if scanner.errors else int(scanner.findings > 0)


if __name__ == "__main__":
    raise SystemExit(main())
