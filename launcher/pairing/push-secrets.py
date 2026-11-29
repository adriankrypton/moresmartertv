"""Sends credentials and device settings to the launcher on the TV over adb.

They are stored encrypted in the launcher's private storage (key in the Android Keystore)
and never become part of the APK. Reads whichever of these files exist in pairing/out/:

  hmip.json          written by register-hmip.py
  bosch-client.p12   written by register-bosch.py
  home.json          your devices, e.g. {"govee": {"ip": "192.168.1.50", "name": "LED"}, "bosch": "192.168.1.60"}

Usage: python push-secrets.py [adb serial, e.g. 192.168.1.40:5555]
The launcher must be installed and adb connected. Only the adb shell may send these values.
"""
import base64, os, shutil, subprocess, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out")
FILES = {"hmip": "hmip.json", "bosch_p12": "bosch-client.p12", "home": "home.json"}


def adb_path():
    if os.environ.get("ADB"):
        return os.environ["ADB"]
    found = shutil.which("adb")
    if found:
        return found
    sdk = os.environ.get("ANDROID_HOME") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
    for name in ("adb.exe", "adb"):
        p = os.path.join(sdk, "platform-tools", name)
        if os.path.exists(p):
            return p
    sys.exit("adb nicht gefunden (ADB=... setzen oder Platform-Tools installieren)")


def main():
    cmd = [adb_path()] + (["-s", sys.argv[1]] if len(sys.argv) > 1 else [])
    cmd += ["shell", "am", "broadcast", "-n", "com.adrian.tvhome/.SecretsImport"]
    sent = []
    for extra, name in FILES.items():
        path = os.path.join(OUT, name)
        if os.path.exists(path):
            with open(path, "rb") as f:
                cmd += ["--es", extra, base64.b64encode(f.read()).decode()]
            sent.append(name)
    if not sent:
        sys.exit("Nichts zu senden: pairing/out/ ist leer.")
    r = subprocess.run(cmd, capture_output=True, text=True)
    result = (r.stdout + r.stderr).strip().splitlines()
    print("Gesendet:", ", ".join(sent))
    print(result[-1] if result else "keine Antwort")
    if "OK" not in (r.stdout or ""):
        sys.exit(1)


if __name__ == "__main__":
    main()
