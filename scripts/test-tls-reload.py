"""Isolated Docker acceptance probe; no production data or system trust changes."""
import hashlib, json, os, pathlib, shutil, socket, ssl, subprocess, time

ROOT = pathlib.Path(__file__).resolve().parents[1]
WORK = ROOT / '.local' / 'tls-reload-test'
OPENSSL = shutil.which('openssl') or r'C:\Program Files\Git\usr\bin\openssl.exe'
NAME = 'beam-tls-reload-test'
VOLUME = 'beam-tls-reload-test-certificates'

def run(*args):
    return subprocess.check_output(args, cwd=ROOT, stderr=subprocess.STDOUT, text=True).strip()

def inspect():
    return json.loads(run('docker', 'inspect', NAME))[0]

def probe(context):
    with socket.create_connection(('127.0.0.1', 18443), timeout=3) as raw:
        with context.wrap_socket(raw, server_hostname='localhost') as conn:
            fingerprint = hashlib.sha256(conn.getpeercert(binary_form=True)).hexdigest()
            conn.sendall(b'GET /api/auth/session HTTP/1.1\r\nHost: localhost:18443\r\nConnection: close\r\n\r\n')
            response = b''
            while chunk := conn.recv(8192):
                response += chunk
            assert b'200' in response.split(b'\r\n',1)[0], 'Session request failed'
            assert b'__Host-BEAM_SESSION=' in response and b'Secure' in response and b'HttpOnly' in response
            return fingerprint

def wait_for(context, expected=None):
    deadline = time.monotonic() + 60
    last_error = None
    while time.monotonic() < deadline:
        try:
            result = probe(context)
            if expected is None or result == expected:
                return result
        except (OSError, AssertionError) as error:
            last_error = error
        time.sleep(1)
    raise RuntimeError(f'TLS readiness/reload timeout: {last_error}')

WORK.mkdir(parents=True, exist_ok=True)
for n in (1,2):
    run(OPENSSL,'req','-x509','-newkey','rsa:2048','-nodes','-days','2',
        '-keyout',str(WORK/f'key{n}.pem'),'-out',str(WORK/f'cert{n}.pem'),
        '-subj','/CN=localhost','-addext','subjectAltName=DNS:localhost', '-set_serial',str(n))
tls=WORK/'mounted'; tls.mkdir(exist_ok=True)
shutil.copyfile(WORK/'cert1.pem',tls/'fullchain.pem')
shutil.copyfile(WORK/'key1.pem',tls/'privkey.pem')
context=ssl.create_default_context()
for n in (1,2): context.load_verify_locations(str(WORK/f'cert{n}.pem'))
run('docker','build','-t','beam-tls-test:local','.')
run('docker','volume','create',VOLUME)
def install_pair(number):
    # Linux filesystem, matching the deployment. Windows bind mounts do not reliably
    # forward filesystem watcher events into Docker Desktop's Linux VM.
    run('docker','run','--rm','--entrypoint','sh',
        '--mount',f'type=bind,source={WORK},target=/source,readonly',
        '-v',f'{VOLUME}:/target','beam-tls-test:local','-c',
        f'cp /source/key{number}.pem /target/privkey.pem.new && '
        f'cp /source/cert{number}.pem /target/fullchain.pem.new && '
        'mv /target/privkey.pem.new /target/privkey.pem && '
        'mv /target/fullchain.pem.new /target/fullchain.pem')
# Initialise ownership on this dedicated, disposable volume.
run('docker','run','--rm','--user','0','--entrypoint','chown',
    '-v',f'{VOLUME}:/target','beam-tls-test:local','10001:10001','/target')
install_pair(1)
run('docker','run','-d','--name',NAME,'--read-only','--cap-drop=ALL',
    '--security-opt=no-new-privileges:true','-p','127.0.0.1:18443:8443',
    '-v',f'{VOLUME}:/run/beam-tls:ro',
    '--tmpfs','/tmp','--tmpfs','/var/lib/beam:uid=10001,gid=10001',
    '--tmpfs','/run/beam-secrets:uid=10001,gid=10001',
    '--tmpfs','/run/beam-native:exec,uid=10001,gid=10001',
    '-e','SPRING_PROFILES_ACTIVE=direct-tls','-e','SERVER_ADDRESS=0.0.0.0',
    '-e','BEAM_PUBLIC_URL=https://localhost:18443','-e','BEAM_DATA_DIR=/var/lib/beam',
    '-e','BEAM_MASTER_KEY_FILE=/run/beam-secrets/master.key',
    '-e','JAVA_TOOL_OPTIONS=-Dorg.sqlite.tmpdir=/run/beam-native -Xmx384m','beam-tls-test:local')
try:
    before=inspect(); first=wait_for(context)
    # Replace the files through the mounted directory, as deployment does.
    install_pair(2)
    der=ssl.PEM_cert_to_DER_cert((WORK/'cert2.pem').read_text())
    expected=hashlib.sha256(der).hexdigest()
    second=wait_for(context,expected); after=inspect()
    assert first != second
    assert before['State']['StartedAt']==after['State']['StartedAt']
    assert before['State']['Pid']==after['State']['Pid']
    assert after['RestartCount']==0
    evidence={'certificateChanged':True,'tlsValidated':True,'secureSessionCookie':True,
        'sameProcess':True,'restartCount':0,'profile':'direct-tls'}
    (WORK/'result.json').write_text(json.dumps(evidence,indent=2))
    print(json.dumps(evidence))
finally:
    run('docker','rm','-f',NAME)
    run('docker','volume','rm',VOLUME)
