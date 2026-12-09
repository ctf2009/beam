"""Alternating native/JVM fresh-process HTTPS measurements, in one isolated container."""
import hashlib
import json
import os
import pathlib
import socket
import ssl
import statistics
import subprocess
import tempfile
import time

root = pathlib.Path(tempfile.mkdtemp(prefix="beam-benchmark-"))
tls = root / "tls"
tls.mkdir()
subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "2",
                "-keyout", str(tls / "privkey.pem"), "-out", str(tls / "fullchain.pem"),
                "-subj", "/CN=localhost", "-addext", "subjectAltName=DNS:localhost"],
               check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
context = ssl.create_default_context(cafile=str(tls / "fullchain.pem"))
commands = {"native": ["/app/beam", "-Xmx256m"],
            "jvm": ["java", "-Xmx256m", "-jar", "/app/beam.jar"]}
results = []

def ready():
    with socket.create_connection(("localhost", 18443), timeout=0.25) as sock:
        with context.wrap_socket(sock, server_hostname="localhost") as conn:
            conn.sendall(b"GET /api/auth/session HTTP/1.1\r\nHost: localhost:18443\r\nConnection: close\r\n\r\n")
            response = b""
            while block := conn.recv(8192):
                response += block
            return response.startswith(b"HTTP/1.1 200") and b'"csrf"' in response

def sample(runtime, iteration, state):
    directory = root / f"{runtime}-{iteration}"
    env = dict(os.environ, BEAM_DATA_DIR=str(directory / "data"),
               BEAM_MASTER_KEY_FILE=str(directory / "key/master.key"),
               BEAM_PUBLIC_URL="https://localhost:18443", SERVER_PORT="18443",
               SPRING_PROFILES_ACTIVE="direct-tls", BEAM_TLS_DIRECTORY=str(tls))
    log_path = directory.with_suffix(f".{state}.log")
    with log_path.open("w") as log:
        started = time.monotonic()
        process = subprocess.Popen(commands[runtime], env=env, stdout=log, stderr=log)
        try:
            while True:
                if process.poll() is not None:
                    raise RuntimeError(log_path.read_text())
                try:
                    if ready():
                        elapsed = time.monotonic() - started
                        break
                except (OSError, ssl.SSLError):
                    pass
                assert time.monotonic() - started < 90, "Readiness timeout"
                time.sleep(0.025)
            time.sleep(2)
            status = pathlib.Path(f"/proc/{process.pid}/status").read_text()
            rss = int(next(line.split()[1] for line in status.splitlines() if line.startswith("VmRSS:")))
            result = {"runtime": runtime, "iteration": iteration, "database": state,
                      "httpsReadySeconds": round(elapsed, 4), "idleRssMiB": round(rss / 1024, 2),
                      "springStartedLine": next(line for line in log_path.read_text().splitlines()
                                                if "Started BeamApplicationKt in " in line)}
            results.append(result)
            print(json.dumps(result), flush=True)
        finally:
            process.terminate()
            process.wait(timeout=20)

for iteration in range(5):
    order = ("native", "jvm") if iteration % 2 == 0 else ("jvm", "native")
    for state in ("empty", "existing"):
        for runtime in order:
            sample(runtime, iteration, state)

summary = {}
for state in ("empty", "existing"):
    summary[state] = {}
    for runtime in commands:
        selected = [row for row in results if row["runtime"] == runtime and row["database"] == state]
        timings = [row["httpsReadySeconds"] for row in selected]
        summary[state][runtime] = {"samples": len(selected), "medianSeconds": statistics.median(timings),
                                  "minSeconds": min(timings), "maxSeconds": max(timings),
                                  "medianIdleRssMiB": statistics.median(row["idleRssMiB"] for row in selected)}
report = {"limits": {"cpus": 2, "containerMemoryMiB": 768, "maxHeapMiB": 256},
          "method": "Fresh process to verified HTTPS session 200; 25ms polling; RSS after 2s idle; alternating order; OS caches not flushed",
          "javaVersion": subprocess.run(["java", "-version"], capture_output=True, text=True).stderr.strip(),
          "hashes": {name: hashlib.sha256(pathlib.Path(path).read_bytes()).hexdigest()
                     for name, path in [("native", "/app/beam"), ("jar", "/app/beam.jar")]},
          "summary": summary, "samples": results}
pathlib.Path("/results/startup.json").write_text(json.dumps(report, indent=2))
print(json.dumps(summary, indent=2), flush=True)
