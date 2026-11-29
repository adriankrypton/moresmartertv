"""Registers the TV launcher as a client on the Bosch Smart Home Controller.

Enter the system password, then hold the button on the controller until the
LEDs flash. The script waits for pairing mode and registers automatically, then sends the
client certificate to the TV with push-secrets.py (third argument: adb serial, optional).
Certificate and key stay in pairing/out/ (kept out of git).
"""
import base64, getpass, json, os, socket, ssl, subprocess, sys, time, urllib.request

if len(sys.argv) < 2:
    sys.exit("Aufruf: python register-bosch.py <IP des Bosch Smart Home Controllers> [Gerätename] [adb-Seriennummer]")
HOST = sys.argv[1]
# Each TV needs its own client id, otherwise pairing a second device replaces the first
DEVICE = sys.argv[2] if len(sys.argv) > 2 else "tv"
CLIENT_ID = "oss_tvhome_" + "".join(ch for ch in DEVICE.lower() if ch.isalnum())
here = os.path.dirname(os.path.abspath(__file__))
out = os.path.join(here, "out")
os.makedirs(out, exist_ok=True)
cert, key = os.path.join(out, "client-cert.pem"), os.path.join(out, "client-key.pem")
p12 = os.path.join(out, "bosch-client.p12")

# Client certificate for the launcher (kept out of git, see .gitignore)
if not os.path.exists(cert):
    subprocess.run(["openssl", "req", "-x509", "-nodes", "-days", "3650", "-newkey", "rsa:2048",
                    "-keyout", key, "-out", cert, "-subj", "/CN=" + CLIENT_ID], check=True)
    # -legacy: Android cannot read OpenSSL 3's default PKCS#12 encryption
    subprocess.run(["openssl", "pkcs12", "-export", "-legacy", "-in", cert, "-inkey", key,
                    "-out", p12, "-passout", "pass:tvhome", "-name", "tvhome"], check=True)

ctx = ssl.create_default_context()
ctx.check_hostname = False
ctx.verify_mode = ssl.CERT_NONE  # controller uses a self-signed certificate
ctx.load_cert_chain(cert, key)

pw = getpass.getpass("Bosch Smart Home Systempasswort: ")
body = json.dumps({"@type": "client", "id": CLIENT_ID, "name": "OSS TV Home " + DEVICE,
                   "primaryRole": "ROLE_RESTRICTED_CLIENT",
                   "certificate": open(cert).read()}).encode()
headers = {"Content-Type": "application/json", "api-version": "3.2",
           "Systempassword": base64.b64encode(pw.encode()).decode()}

print("Jetzt die Taste am Controller KURZ drücken (Controller II) - ich warte bis zu 10 Minuten ...")
for _ in range(300):
    try:
        req = urllib.request.Request(f"https://{HOST}:8443/smarthome/clients", body, headers, method="POST")
        with urllib.request.urlopen(req, context=ctx, timeout=10) as r:
            print("HTTP", r.status, "- erfolgreich registriert. Sende das Zertifikat an den Fernseher ...")
            subprocess.run([sys.executable, os.path.join(here, "push-secrets.py")] + sys.argv[3:4])
            break
    except urllib.error.HTTPError as e:
        print("HTTP", e.code, e.read().decode(errors="replace")[:300])
        if e.code in (401, 403):
            print("Passwort falsch oder Pairing-Modus nicht aktiv.")
        break
    except (ssl.SSLError, socket.timeout, ConnectionError, urllib.error.URLError):
        time.sleep(2)
else:
    print("Kein Pairing-Modus erkannt (10 Minuten gewartet).")
