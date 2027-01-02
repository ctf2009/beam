"""Black-box native acceptance. Run in the isolated Dockerfile.native smoke stage.

Uses disposable storage and synthetic cache links; never contacts media providers.
The executable, not a JVM or test replacement, handles every HTTP request.
"""
import base64
import hashlib
import hmac
import http.cookiejar
import json
import os
import pathlib
import pty
import re
import select
import shutil
import socket
import sqlite3
import ssl
import struct
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

ROOT = pathlib.Path(tempfile.mkdtemp(prefix="beam-native-"))
ENV = dict(os.environ, BEAM_DATA_DIR=str(ROOT / "data"),
           BEAM_DISCOVERY_INDEXER_BUDGET_MS="20000",
           BEAM_MASTER_KEY_FILE=str(ROOT / "secrets/master.key"),
           BEAM_PUBLIC_URL="https://localhost:18443", SERVER_PORT="18443",
           SPRING_PROFILES_ACTIVE="direct-tls", BEAM_TLS_DIRECTORY=str(ROOT / "tls"))
PASSWORD = "Native-probe-only-password-8472"
BIN = "/app/beam"
checks = []

assert shutil.which("java") is None, "This proof must run without an installed JVM"
assert pathlib.Path(BIN).read_bytes()[:4] == b"\x7fELF", "Expected a Linux ELF executable"

def check(name):
    checks.append(name)
    print("PASS " + name, flush=True)

def cli(arguments, exchanges):
    master, slave = pty.openpty()
    process = subprocess.Popen([BIN] + arguments, env=ENV, stdin=slave, stdout=slave, stderr=slave)
    os.close(slave)
    output = b""
    try:
        for prompt, answer in exchanges:
            deadline = time.monotonic() + 60
            while prompt.encode() not in output:
                assert time.monotonic() < deadline, "CLI prompt timeout: " + prompt
                if select.select([master], [], [], 1)[0]:
                    try:
                        output += os.read(master, 65536)
                    except OSError:
                        raise AssertionError(output.decode(errors="replace"))
            for port in (8443, 18443):
                probe = socket.socket()
                try:
                    assert probe.connect_ex(("127.0.0.1", port)) != 0, "Operator CLI opened a listener"
                finally:
                    probe.close()
            os.write(master, answer.encode() + b"\n")
            output = b""
        while process.poll() is None:
            if select.select([master], [], [], 1)[0]:
                try:
                    output += os.read(master, 65536)
                except OSError:
                    break
        assert process.wait(timeout=30) == 0, output.decode(errors="replace")
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()
        os.close(master)

def certificate(number):
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
                    "-keyout", str(ROOT / f"key{number}.pem"), "-out", str(ROOT / f"cert{number}.pem"),
                    "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost",
                    "-set_serial", str(number)], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

def install_certificate(number):
    for source, target in [(f"key{number}.pem", "privkey.pem"), (f"cert{number}.pem", "fullchain.pem")]:
        destination = ROOT / "tls" / target
        staged = destination.with_suffix(".new")
        staged.write_bytes((ROOT / source).read_bytes())
        staged.chmod(0o600)
        staged.replace(destination)

class Browser:
    def __init__(self):
        self.cookies = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies),
                                                 urllib.request.HTTPSHandler(context=context))
    def call(self, path, method="GET", body=None, expected=200, csrf=True, origin=None):
        headers = {}
        if method != "GET":
            headers["Origin"] = origin or ENV["BEAM_PUBLIC_URL"]
            if csrf:
                headers["X-CSRF-TOKEN"] = self.call("/api/auth/session")[0]["csrf"]["token"]
        if body is not None:
            headers["Content-Type"] = "application/json"
        request = urllib.request.Request(ENV["BEAM_PUBLIC_URL"] + path,
                                         data=None if body is None else json.dumps(body).encode(),
                                         headers=headers, method=method)
        try:
            response = self.opener.open(request, timeout=15)
        except urllib.error.HTTPError as error:
            response = error
        raw = response.read()
        assert response.status == expected, f"{method} {path.split('/addon/')[0]}: {response.status}, {raw[:500]!r}"
        return (json.loads(raw) if "application/json" in response.headers.get("Content-Type", "") else raw), response.headers
    def login(self, username, password):
        return self.call("/api/auth/login", "POST", {"username": username, "password": password})[0]

def fingerprint():
    with socket.create_connection(("localhost", 18443), timeout=2) as sock:
        with context.wrap_socket(sock, server_hostname="localhost") as tls:
            return hashlib.sha256(tls.getpeercert(binary_form=True)).hexdigest()

def start():
    log = open(ROOT / "server.log", "a")
    began = time.monotonic()
    process = subprocess.Popen([BIN], env=ENV, stdout=log, stderr=log)
    for _ in range(120):
        if process.poll() is not None:
            raise AssertionError((ROOT / "server.log").read_text())
        try:
            Browser().call("/api/auth/session")
            return process, time.monotonic() - began
        except (OSError, urllib.error.URLError):
            time.sleep(0.25)
    process.kill()
    raise AssertionError("Startup timeout")

def stop(process):
    process.terminate()
    process.wait(timeout=20)

(ROOT / "tls").mkdir()
for number in (1, 2):
    certificate(number)
install_certificate(1)
context = ssl.create_default_context()
for number in (1, 2):
    context.load_verify_locations(str(ROOT / f"cert{number}.pem"))

cli(["admin", "bootstrap"], [("Admin username:", "nativeadmin"), ("Password (", PASSWORD), ("Repeat password:", PASSWORD)])
check("interactive admin bootstrap and SQLite initialization")
server, ready_seconds = start()
try:
    admin = Browser()
    page, _ = admin.call("/")
    assert b"<html" in page
    asset = re.search(rb'src="(/assets/[^"]+\.js)"', page)
    assert asset, "No bundled UI script"
    admin.call(asset[1].decode())
    assert admin.login("nativeadmin", PASSWORD)["stage"] == "AUTHENTICATED"
    check("bundled UI, Argon2 login and JSON request/response")
    _, headers = Browser().call("/api/auth/session")
    assert "Secure" in headers["Set-Cookie"] and "HttpOnly" in headers["Set-Cookie"]
    admin.call("/api/admin/users", "POST", {"username": "blocked"}, expected=403, csrf=False)
    admin.call("/api/admin/users", "POST", {"username": "blocked"}, expected=403, origin="https://foreign.invalid")
    check("secure cookies, CSRF and origin rejection")
    user_info, _ = admin.call("/api/admin/users", "POST", {"username": "nativeuser"}, expected=201)
    user = Browser()
    assert user.login("nativeuser", user_info["temporaryPassword"])["stage"] == "CHANGE_PASSWORD"
    user.call("/api/auth/required-password-change", "POST", {"newPassword": PASSWORD})
    user.call("/api/admin/users", expected=403)
    check("user provisioning, required password change and role isolation")
    db = sqlite3.connect(ROOT / "data/beam.db")
    assert db.execute("PRAGMA journal_mode").fetchone()[0] == "wal"
    master = (ROOT / "secrets/master.key").read_bytes()
    paths = []
    for variant, provider in enumerate(("premiumize", "torbox", "torbox")):
        config, _ = user.call("/api/configurations", "POST", {"name": provider, "provider": provider,
                              "providerKey": "synthetic-provider-secret", "fastResults": variant == 2,
                              "targetStreams": 1 if variant == 2 else 3}, expected=201)
        installation, _ = user.call(f"/api/configurations/{config['id']}/installation")
        path = installation["manifestUrl"].removeprefix(ENV["BEAM_PUBLIC_URL"])
        user.call(path)
        cipher, revision = db.execute("SELECT secret,revision FROM configurations WHERE id=?", (config["id"],)).fetchone()
        raw = base64.b64decode(cipher[3:])
        assert AESGCM(master).decrypt(raw[:12], raw[12:], ("provider:" + config["id"]).encode()) == b"synthetic-provider-secret"
        scope = "" if provider == "premiumize" else "torbox:"
        cache_key = f"beam:user-torrent:{scope}{user_info['id']}:{config['id']}:movie:tt0000001"
        ttl = 3600 if provider == "premiumize" else 1800
        version = f"streams-v8:movie-v4:discovery-v3:0:{revision}:{ttl}"
        payload = {"streams": [{"name": "Native probe | 1080p", "description": "Synthetic fixture",
                               "url": "https://media.invalid/native-test.mp4", "behaviorHints": {"notWebReady": False}}],
                   "packDerived": False, "createdAt": int(time.time() * 1000)}
        if provider == "torbox":
            version = f"torbox-results-v1:movie-v4:discovery-v3:0:{revision}:{ttl}"
            now = int(time.time() * 1000)
            content = {"title": {"imdbId": "tt0000001", "type": "movie", "title": "Native probe",
                                  "startYear": 2026, "endYear": None, "source": "CINEMETA", "sourceId": "tt0000001"},
                       "episode": None, "seasonEpisodes": []}
            candidate = {"source": "fixture", "indexerId": None, "rawTitle": "Native.probe.2026.1080p.WEB.H265",
                         "packageSizeBytes": 1000, "infoHash": "a" * 40}
            payload = {"content": content, "files": [{"content": content,
                        "media": {"infoHash": "a" * 40, "releaseTitle": candidate["rawTitle"], "path": "Native.probe.mkv",
                                  "size": 1000, "facts": {"resolution": "1080p", "source": "WEB", "codec": "H265"}},
                        "torrentId": 1000, "fileId": 2, "url": "https://media.invalid/native-test.mp4",
                        "resolvedAt": now, "expiresAt": now + 600000, "packDerived": False}],
                       "pending": [{"candidate": candidate, "attempts": 0, "retryAt": 0, "reason": "UNSTARTED"}] if variant == 2 else [],
                       "candidates": [candidate], "settledHashes": [] if variant == 2 else ["a" * 40],
                       "discoveryComplete": True, "discoveryRetryAt": 0, "discoveryAttempts": 0,
                       "reason": "TARGET_REACHED" if variant == 2 else "COMPLETE", "createdAt": now, "startedAt": now}
        iv = os.urandom(12)
        encrypted = "v1:" + base64.b64encode(iv + AESGCM(master).encrypt(iv, json.dumps(payload).encode(), ("cache:" + cache_key).encode())).decode()
        db.execute("INSERT INTO content_cache VALUES(?,?,?,?,?)", (cache_key, encrypted, int(time.time() * 1000) + 600000, 1, version))
        db.commit()
        stream_path = path.replace("manifest.json", "stream/movie/tt0000001.json")
        streams, headers = user.call(stream_path)
        assert headers["X-Beam-User-Cache"] == "HIT", "Native cached JSON was not readable"
        assert len(streams["streams"]) == 1
        paths.append(stream_path)
    check("both provider manifests, AES-GCM storage and private cache deserialization")
    history, _ = admin.call("/api/admin/search-history")
    assert len(history["entries"]) == 3 and all(entry["cacheHit"] for entry in history["entries"]), "No cache-hit search history"
    check("search history serialization and readback")
    # Exercise real anime enrichment and telemetry without external network access.
    now = int(time.time() * 1000)
    db.execute("""INSERT INTO metadata_titles
        (imdb_id,media_type,title,start_year,source,source_id,fetched_at,expires_at,last_accessed_at,payload_bytes,episode_count)
        VALUES('tt0000002','series','Native Anime',2026,'CINEMETA','tt0000002',?,?,?,500,1)""", (now, now + 600000, now))
    db.execute("""INSERT INTO metadata_episodes
        (video_id,series_imdb_id,season,episode,title,released_at,tvdb_id)
        VALUES('tt0000002:1:1','tt0000002',1,1,'Synthetic episode','2026-01-01T00:00:00Z',42)""")
    snapshot = {"imdbId": "tt0000002", "source": "https://example.invalid/mapping", "fetchedAt": now,
                "episodes": [{"tvdbId": 42, "absoluteNumber": 7, "airDate": "2026-01-01"}],
                "aliases": ["Native Anime"], "status": "FOUND"}
    db.execute("INSERT INTO content_cache VALUES(?,?,?,?,?)", (
        "beam:anime-mapping:anizip:tt0000002", json.dumps(snapshot), now + 600000, 0, "anizip-v1"))
    db.commit()
    series_path = paths[0].replace("stream/movie/tt0000001.json", "stream/series/tt0000002:1:1.json")
    _, headers = user.call(series_path)
    assert headers["X-Beam-Series-Status"] == "NOT_CONFIGURED", "Series did not reach discovery after enrichment"
    history, _ = admin.call("/api/admin/search-history")
    series_entry = next(entry for entry in history["entries"] if entry["videoId"] == "tt0000002:1:1")
    assert series_entry["counts"]["ANIME_VERIFIED_EPISODES"] == 1
    assert any(stage["stage"] == "beam.anime.mapping" and stage["outcome"] == "VERIFIED" for stage in series_entry["stages"])
    check("anime mapping cache deserialization, real telemetry and series discovery")
    # Resolve an indexer download redirect with the real native HTTP client and SQLite cache.
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
    import threading
    class TorrentFixture(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass
        def do_GET(self):
            assert self.headers.get("X-Api-Key") == "fixture-key"
            if self.path.startswith("/7/download"):
                time.sleep(4.25)  # Paced valid response must survive the former four-second cutoff.
                self.send_response(302)
                self.send_header("Location", "magnet:?xt=urn:btih:" + "b" * 40)
                self.end_headers()
                return
            payload = ([{"id": 7, "name": "Fixture", "enable": True, "protocol": "torrent"}]
                       if self.path == "/api/v1/indexer" else
                       [{"title": "Unrelated Documentary S01E01", "indexerId": 7,
                         "downloadUrl": fixture_url + "/7/download?apikey=fixture-key&link=fixture"}])
            body = json.dumps(payload).encode()
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
    fixture = ThreadingHTTPServer(("127.0.0.1", 0), TorrentFixture)
    fixture_url = f"http://127.0.0.1:{fixture.server_port}"
    threading.Thread(target=fixture.serve_forever, daemon=True).start()
    iv = os.urandom(12)
    secret = "v1:" + base64.b64encode(iv + AESGCM(master).encrypt(iv, b"fixture-key", b"prowlarr:1")).decode()
    try:
        db.execute("INSERT INTO prowlarr_connection(id,base_url,secret,enabled,mode,revision) VALUES(1,?,?,1,'GENERIC',1)", (fixture_url, secret))
        db.commit()
        user.call(series_path)
        identities = db.execute("SELECT cache_key,payload FROM content_cache WHERE cache_key LIKE 'beam:indexer:prowlarr:identity:%'").fetchall()
        assert identities and all(json.loads(row[1]) == "b" * 40 for row in identities)
        assert "fixture-key" not in str(identities) and "/download" not in str(identities)
        check("native paced torrent-link resolution and credential-free identity cache")
    finally:
        fixture.shutdown()
        fixture.server_close()
        db.execute("DELETE FROM prowlarr_connection")
        db.commit()
    before = fingerprint()
    install_certificate(2)
    for _ in range(60):
        time.sleep(0.5)
        if fingerprint() != before:
            break
    assert fingerprint() != before and server.poll() is None
    check("TLS certificate replacement without process restart")
    rss = next(line for line in pathlib.Path(f"/proc/{server.pid}/status").read_text().splitlines() if line.startswith("VmRSS:"))
    db.close()
    stop(server)
    server, restart_seconds = start()
    user = Browser()
    assert user.login("nativeuser", PASSWORD)["stage"] == "AUTHENTICATED"
    for path in paths:
        _, headers = user.call(path)
        assert headers["X-Beam-User-Cache"] == "HIT"
    check("database, key and private cache survive restart")
    admin = Browser()
    admin.login("nativeadmin", PASSWORD)
    admin.call("/api/admin/security/mfa", "PUT", {"requireAdminMfa": True, "requireUserMfa": False})
    admin = Browser()
    assert admin.login("nativeadmin", PASSWORD)["stage"] == "ENROL_MFA"
    enrolment, _ = admin.call("/api/auth/mfa/enrolment", "POST", {})
    digest = hmac.new(base64.b32decode(enrolment["secret"]), struct.pack(">Q", int(time.time()) // 30), hashlib.sha1).digest()
    offset = digest[-1] & 15
    code = str((struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7fffffff) % 1000000).zfill(6)
    confirmed, _ = admin.call("/api/auth/mfa/enrolment/confirm", "POST", {"enrolmentId": enrolment["enrolmentId"], "code": code})
    assert confirmed["stage"] == "AUTHENTICATED"
    check("MFA policy enforcement, encrypted enrolment and TOTP confirmation")
finally:
    if server.poll() is None:
        stop(server)
cli(["admin", "reset-mfa"], [("Type RESET:", "RESET")])
with sqlite3.connect(ROOT / "data/beam.db") as recovered:
    assert recovered.execute("SELECT mfa_secret FROM accounts WHERE role='ADMIN'").fetchone()[0] is None
    assert recovered.execute("SELECT require_admin FROM mfa_policy").fetchone()[0] == 1
check("interactive admin recovery command")
print(json.dumps({"checks": checks, "readySeconds": ready_seconds, "restartSeconds": restart_seconds,
                  "residentMemory": rss, "binaryBytes": pathlib.Path(BIN).stat().st_size,
                  "binarySha256": hashlib.sha256(pathlib.Path(BIN).read_bytes()).hexdigest()}, indent=2))
