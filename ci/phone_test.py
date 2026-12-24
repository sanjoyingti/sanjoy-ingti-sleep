#!/usr/bin/env python3
"""Uses the app on an emulator the way a person would, and checks that it does what it says.

    python3 ci/phone_test.py path/to/app.apk [path/to/debug.apk]

Apps are cut off for real (network traffic is sent as each app's own user id) and phone calls really
come in (through the emulator's modem). Screenshots and logs end up in the folder $OUT.
"""

import functools
import http.server
import os
import re
import shlex
import shutil
import socketserver
import subprocess
import sys
import threading
import time
import traceback
import xml.etree.ElementTree as ET
import zipfile

PKG = "com.sanjoyingti.sleep"
OUT = os.environ.get("OUT", "phone-test")
SDK = os.environ.get("ANDROID_HOME", "")
SLOW = float(os.environ.get("SLOW", "1"))
WEB_PORT, TICK_PORT = 8123, 8124
WHATSAPP, MESSENGER = "com.whatsapp", "com.facebook.orca"
SIM_PAGE = "com.samsung.android.app.telephonyui"

results = []


# --- talking to the phone ---------------------------------------------------------------------

def adb(*args, timeout=60, binary=False):
    try:
        done = subprocess.run(["adb", *args], capture_output=True, timeout=timeout * SLOW)
    except subprocess.TimeoutExpired:
        return b"" if binary else ""
    return done.stdout if binary else (done.stdout + done.stderr).decode("utf8", "replace").strip()


def sh(command, timeout=60):
    return adb("shell", command, timeout=timeout)


def root(command, timeout=60):
    """For what the test may only do as root. In the second half it is not root itself, see [be]."""
    return sh(f"su 0 sh -c {shlex.quote(command)}", timeout)


def pause(seconds):
    time.sleep(seconds * SLOW)


def shot(name):
    data = adb("exec-out", "screencap", "-p", binary=True)
    if data:
        with open(f"{OUT}/{name}.png", "wb") as f:
            f.write(data)


def nodes():
    """Everything on the screen, or an empty list while it is still moving."""
    sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
    text = sh("cat /sdcard/ui.xml")
    start = text.find("<?xml")
    if start < 0:
        return []
    try:
        return [n.attrib for n in ET.fromstring(text[start:]).iter("node")]
    except ET.ParseError:
        return []


def find(tag=None, text=None, cls=None):
    """The first thing on the screen with this test tag or matching this text."""
    for n in nodes():
        if tag and n.get("resource-id", "").split("/")[-1] != tag:
            continue
        shown = n.get("text") or n.get("content-desc") or ""
        if text and not re.search(text, shown):
            continue
        if cls and cls not in n.get("class", ""):
            continue
        return n
    return None


def unfreeze():
    """Closes Android's "isn't responding" question about other apps; slow test machines cause those."""
    shown = [n for n in nodes() if "isn't responding" in n.get("text", "").replace("\u2019", "'")]
    if not shown or "Sanjoy" in shown[0]["text"]:
        return
    print("  (Android says:", shown[0]["text"] + ")", flush=True)
    for n in nodes():
        if n.get("text") in ("Wait", "Close app"):
            x, y = centre(n)
            sh(f"input tap {x} {y}")
            pause(4)
            return


def wait_for(tag=None, text=None, timeout=20, gone=False):
    end = time.time() + timeout * SLOW
    while time.time() < end:
        n = find(tag, text)
        if bool(n) != gone:
            return n or True
        time.sleep(0.5)
    return None


def centre(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n["bounds"]))
    return (x1 + x2) // 2, (y1 + y2) // 2


def tap(tag=None, text=None, timeout=20, scroll=True):
    n = wait_for(tag, text, timeout=4 if scroll else timeout)
    tries = 0
    while n is None and scroll and tries < 5:
        w, h = screen()
        sh(f"input swipe {w // 2} {int(h * 0.75)} {w // 2} {int(h * 0.40)} 250")
        pause(0.8)
        n = find(tag, text)
        tries += 1
    if n is None:
        raise AssertionError(f"not on the screen: {tag or text}")
    x, y = centre(n)
    sh(f"input tap {x} {y}")
    pause(1)
    return n


def reach(tag=None, text=None, timeout=30):
    """Looks for something on the whole page, from the top down, until it is there."""
    end = time.time() + timeout * SLOW
    while True:
        to_top()
        for _ in range(4):
            n = find(tag, text)
            if n:
                return n
            w, h = screen()
            sh(f"input swipe {w // 2} {int(h * 0.75)} {w // 2} {int(h * 0.40)} 250")
            pause(0.8)
        if time.time() > end:
            return None


@functools.lru_cache
def screen():
    numbers = re.findall(r"(\d+)x(\d+)", sh("wm size"))
    return tuple(map(int, numbers[-1]))


def to_top():
    w, h = screen()
    for _ in range(3):
        sh(f"input swipe {w // 2} {int(h * 0.35)} {w // 2} {int(h * 0.85)} 150")
    pause(0.8)


def open_app():
    sh(f"am start -W -n {PKG}/.MainActivity")
    pause(1.5)
    unfreeze()


def in_front(name):
    return name in sh("dumpsys activity activities | grep -m1 topResumedActivity")


def screen_text():
    return " | ".join(filter(None, (n.get("text") for n in nodes())))


def is_on(tag):
    n = wait_for(tag, timeout=8)
    return bool(n) and n.get("checked") == "true"


# --- checks -----------------------------------------------------------------------------------

def check(name, ok, detail=""):
    results.append((name, bool(ok), str(detail)))
    print(f"{'PASS' if ok else 'FAIL'}  {name}" + (f"   [{detail}]" if detail and not ok else ""), flush=True)
    return ok


def section(title):
    def wrap(fn):
        @functools.wraps(fn)
        def run():
            print(f"\n== {title}", flush=True)
            try:
                fn()
            except Exception as problem:
                shot(f"problem_{fn.__name__}")
                print(screen_text()[:1500], flush=True)
                traceback.print_exc()
                check(f"{title}: finished", False, problem)
        return run
    return wrap


# --- the world outside the phone --------------------------------------------------------------

class Web(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        body = b"hello from outside"
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


class Tick(socketserver.BaseRequestHandler):
    """Sends something twice a second for as long as the other side is there, like a chat app's line."""

    def handle(self):
        try:
            while True:
                self.request.sendall(b"tick\n")
                time.sleep(0.5)
        except OSError:
            pass


def serve():
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    socketserver.ThreadingTCPServer.daemon_threads = True
    for port, handler in ((WEB_PORT, Web), (TICK_PORT, Tick)):
        server = socketserver.ThreadingTCPServer(("0.0.0.0", port), handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()


def uid(pkg):
    found = re.search(rf"^package:{re.escape(pkg)} uid:(\d+)", sh(f"pm list packages -U {pkg}"), re.M)
    return found.group(1) if found else None


def reaches(user, host="10.0.2.2", port=WEB_PORT, expect="hello from outside"):
    """Asks for a web page as this user id, exactly as an app with that id would."""
    # The sleep keeps the line open until the answer has had time to arrive.
    command = (f"su {user} sh -c '(printf \"GET / HTTP/1.0\\r\\nHost: {host}\\r\\n\\r\\n\"; sleep 3) | "
               f"timeout {int(8 * SLOW)} toybox nc -w {int(6 * SLOW)} {host} {port}'")
    return expect in sh(command, timeout=30)


def awake(*pkgs):
    """Android itself blocks apps that sit in the background. Lift that, so only our app can be the cause."""
    sh("cmd deviceidle whitelist " + " ".join(f"+{p}" for p in pkgs))


def vpn_is_up():
    return "VPN CONNECTED" in sh("dumpsys connectivity | grep -i 'type: VPN\\|VPN CONNECTED\\|VPN\\[' | head -5") \
        or re.search(r"\btun\d", sh("ip link")) is not None


def wait_until(condition, timeout=20):
    end = time.time() + timeout * SLOW
    while time.time() < end:
        if condition():
            return True
        time.sleep(0.7)
    return False


def tools():
    folder = f"{SDK}/build-tools/" + sorted(os.listdir(f"{SDK}/build-tools"))[-1]
    platforms = [p for p in os.listdir(f"{SDK}/platforms") if os.path.exists(f"{SDK}/platforms/{p}/android.jar")]
    return folder, f"{SDK}/platforms/{sorted(platforms)[-1]}/android.jar"


def pack(folder, resources=None, code=None):
    """Turns AndroidManifest.xml in this folder, and what goes with it, into a signed app."""
    bin, jar = tools()
    key = f"{OUT}/stand_in.jks"
    if not os.path.exists(key):
        subprocess.run(["keytool", "-genkeypair", "-keystore", key, "-storepass", "standin", "-keypass", "standin",
                        "-alias", "a", "-keyalg", "RSA", "-dname", "CN=stand-in"], check=True, capture_output=True)
    link = [f"{bin}/aapt2", "link", "-I", jar, "--manifest", f"{folder}/AndroidManifest.xml", "-o", f"{folder}/raw.apk"]
    if resources:
        subprocess.run([f"{bin}/aapt2", "compile", "--dir", resources, "-o", f"{folder}/res.zip"], check=True)
        link.append(f"{folder}/res.zip")
    subprocess.run(link, check=True)
    if code:
        with zipfile.ZipFile(f"{folder}/raw.apk", "a") as apk:
            apk.write(code, "classes.dex")
    subprocess.run([f"{bin}/zipalign", "-f", "4", f"{folder}/raw.apk", f"{folder}/app.apk"], check=True)
    subprocess.run([f"{bin}/apksigner", "sign", "--ks", key, "--ks-pass", "pass:standin", f"{folder}/app.apk"],
                   check=True, capture_output=True)
    return f"{folder}/app.apk"


def make_stand_in(pkg, label):
    """An empty app with the package name of a real one, so no real one has to be downloaded."""
    folder = f"{OUT}/tmp_{pkg}"
    os.makedirs(folder, exist_ok=True)
    with open(f"{folder}/AndroidManifest.xml", "w") as f:
        f.write(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{pkg}">
  <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="35"/>
  <uses-permission android:name="android.permission.INTERNET"/>
  <application android:label="{label}" android:hasCode="false">
    <activity android:name="android.app.Activity" android:exported="true"><intent-filter>
      <action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/>
    </intent-filter></activity>
  </application>
</manifest>""")
    return pack(folder)


TOOLS = "/data/local/tmp/tools.dex"


def make_samsung_pages():
    """Copies of Samsung's pages for SIMs and access points. Puts the tools that need root on the phone as well."""
    folder = f"{OUT}/tmp_{SIM_PAGE}"
    os.makedirs(f"{folder}/res/values", exist_ok=True)
    os.makedirs(f"{folder}/classes", exist_ok=True)
    with open(f"{folder}/res/values/ids.xml", "w") as f:
        f.write("<resources>" + "".join(f'<item type="id" name="{n}"/>' for n in ("simName", "plmn", "switch_widget"))
                + "</resources>")
    with open(f"{folder}/AndroidManifest.xml", "w") as f:
        f.write(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{SIM_PAGE}">
  <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="34"/>
  <application android:label="SIM manager" android:theme="@android:style/Theme.DeviceDefault.Light.NoActionBar">
    <activity android:name=".SimPageActivity" android:exported="true"><intent-filter>
      <action android:name="android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS"/>
      <category android:name="android.intent.category.DEFAULT"/>
    </intent-filter></activity>
    <activity android:name=".PointListActivity" android:exported="true" android:label="Access Point Names"
        android:launchMode="singleTask" android:theme="@android:style/Theme.DeviceDefault.Light"><intent-filter>
      <action android:name="android.settings.APN_SETTINGS"/>
      <category android:name="android.intent.category.DEFAULT"/>
    </intent-filter></activity>
    <activity android:name=".PointFormActivity" android:theme="@android:style/Theme.DeviceDefault.Light"/>
  </application>
</manifest>""")
    bin, jar = tools()
    here = os.path.join(os.path.dirname(os.path.abspath(__file__)), "samsung_pages")
    subprocess.run(["javac", "-nowarn", "--release", "11", "-cp", jar, "-d", f"{folder}/classes",
                    *(os.path.join(here, name) for name in sorted(os.listdir(here)))], check=True)
    classes = [os.path.join(at, name) for at, _, names in os.walk(f"{folder}/classes") for name in names]
    subprocess.run([f"{bin}/d8", "--lib", jar, "--min-api", "29", "--output", folder, *classes], check=True)
    adb("push", f"{folder}/classes.dex", TOOLS)
    sh(f"chmod 644 {TOOLS}")
    return pack(folder, f"{folder}/res", f"{folder}/classes.dex")


def sim_tool(what, value):
    """See SimTool.java."""
    said = root(f"CLASSPATH={TOOLS} app_process / SimTool {what} {subscription()} {value}")
    print(f"  SIM {what} {value}: {said}", flush=True)


def install(apk):
    return adb("install", "-r", "-t", apk, timeout=180)


# --- phone calls ------------------------------------------------------------------------------

CALLER, FRIEND = "5551234567", "5553331212"  # 5557654321 is the emulator's own voicemail number.


def ring(number, seconds=8):
    """Calls the phone. Returns whether it rang, and whether the phone turned the caller away itself."""
    since = sh("date '+%m-%d %H:%M:%S.000'")
    adb("emu", "gsm", "call", number)
    states = []
    end = time.time() + seconds * SLOW
    while time.time() < end:
        found = re.findall(r"mCallState=(\d)", sh("dumpsys telephony.registry"))
        states.append("1" if "1" in found else "0")
        time.sleep(0.4)
    log = adb("logcat", "-d", "-T", since, "-s", "Telecom:*", timeout=60)
    with open(f"{OUT}/telecom_{number}_{int(time.time())}.log", "w") as f:
        f.write(f"states: {''.join(states)}\n{log}")
    rang = states[-1] == "1" and "allow call" in log
    declined = states[-1] == "0" and "blocked call, rejecting" in log
    adb("emu", "gsm", "cancel", number)
    pause(2)
    return rang, declined


def sims():
    """Android's own list of SIMs: (id, slot, on)."""
    rows = root("content query --uri content://telephony/siminfo --projection _id:sim_id:uicc_applications_enabled")
    return [(int(i), int(slot), on == "1") for i, slot, on in
            re.findall(r"_id=(\d+), sim_id=(-?\d+), uicc_applications_enabled=(\d)", rows)]


def sim_is_on():
    return any(on for _, _, on in sims())


def film(name, seconds):
    """Pictures of what happens by itself. Reading the screen would switch accessibility services off."""
    for i in range(seconds):
        shot(f"{name}_{i}")
        pause(0.6)


def knows_friend():
    """Whether Android itself would recognise the friend's number when it calls."""
    found = sh(f"content query --uri content://com.android.contacts/phone_lookup_enterprise/{FRIEND}")
    print("  the phone knows", FRIEND, "as:", found[:300], flush=True)
    return "Friend" in found


def add_friend():
    """Saves a contact the way a person does, in the Contacts app."""
    sh("am start -W -a android.intent.action.INSERT -t vnd.android.cursor.dir/contact "
       f"-e name Friend -e phone {FRIEND}")
    pause(4)
    for turn in range(6):
        unfreeze()
        shot(f"contact_editor_{turn}")
        button = find(text="^(Save|Skip|Got it|Not now|No thanks|Don.t allow|Device only|Device|OK|Done)$")
        if button is None:
            break
        x, y = centre(button)
        sh(f"input tap {x} {y}")
        pause(3)
        if knows_friend():
            return True
    print(screen_text()[:800], flush=True)
    return knows_friend()


# --- the test itself --------------------------------------------------------------------------

@section("Getting ready")
def prepare():
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    sh("svc power stayon true; settings put system screen_off_timeout 1800000; wm dismiss-keyguard; input keyevent 82")
    sh("settings put secure show_ime_with_hard_keyboard 0; logcat -G 16M")
    for pkg in (PKG, WHATSAPP, MESSENGER):
        adb("uninstall", pkg)
    print("Android", sh("getprop ro.build.version.release"), "/ API", sh("getprop ro.build.version.sdk"))
    if os.environ.get("OLD_APK"):
        check("the version before installs", "Success" in install(os.environ["OLD_APK"]))
        sh(f"am start -W -n {PKG}/.MainActivity")
        pause(3)
        check("this version installs over it", "Success" in install(sys.argv[1]))
        pause(3)
        print("  now installed:", sh(f"dumpsys package {PKG} | grep -m1 versionName"),
              "/ Android has opened it again by itself:", in_front(PKG))
        # The app looks at what is installed each time it comes to the front, so leave it before
        # the next app is installed.
        sh("input keyevent HOME")
    else:
        check("the app installs", "Success" in install(sys.argv[1]))
    check("a stand-in for WhatsApp installs", "Success" in install(make_stand_in(WHATSAPP, "WhatsApp")))
    awake(WHATSAPP, "com.android.chrome", "com.google.android.gms")
    sh("cmd uimode night no")
    only = os.environ.get("ONLY")
    if only and "set_up" not in only.split(",") or os.environ.get("PART") == "second":
        # A part that runs on its own finds the phone the way the parts before it would have left it.
        allow_everything()


def allow_everything():
    """What the app has asked for by the time someone has used all of it."""
    for permission in ("READ_PHONE_STATE", "READ_CONTACTS", "POST_NOTIFICATIONS"):
        sh(f"pm grant {PKG} android.permission.{permission}")
    sh(f"cmd role add-role-holder android.app.role.CALL_SCREENING {PKG}")
    choose_shortcut()


@section("First look")
def first_look():
    open_app()
    check("the main screen opens", wait_for("switch_apps", timeout=40))
    wait_for(text="WhatsApp.*go offline", timeout=20)
    text = screen_text()
    check("it says everyone can reach you", "Everyone can reach you" in text, text)
    check("it names WhatsApp as one that goes offline", re.search(r"WhatsApp.* go offline", text), text)
    check("it names Chrome as one that keeps internet", re.search(r"Only .*Chrome.* can still use the internet", text), text)
    shot("01_everyone_can_reach_you")


@section("Cutting off apps")
def cut_off():
    whatsapp, chrome = uid(WHATSAPP), uid("com.android.chrome")
    play = uid("com.google.android.gms")
    check("before: WhatsApp reaches the internet", reaches(whatsapp))
    check("before: Chrome reaches the internet", reaches(chrome))
    check("before: WhatsApp reaches the wider internet", reaches(whatsapp, "example.com", 80, "HTTP/1"))
    check("before: Chrome reaches the wider internet", reaches(chrome, "example.com", 80, "HTTP/1"))

    # A line that was open before the switch, like the one a chat app keeps to hear about calls.
    sh(f"rm -f /data/local/tmp/ticks; touch /data/local/tmp/ticks; chmod 666 /data/local/tmp/ticks")
    subprocess.Popen(["adb", "shell", f"su {whatsapp} sh -c 'toybox nc 10.0.2.2 {TICK_PORT} > /data/local/tmp/ticks'"],
                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    pause(3)
    size = lambda: int(re.findall(r"\d+", sh("wc -c /data/local/tmp/ticks") or "0")[0])
    first = size()
    pause(2)
    check("before: WhatsApp's open line receives", size() > first > 0, f"{first} then {size()}")

    tap("switch_apps")
    check("the app explains the VPN question first", wait_for("explain_continue"))
    shot("02_explains_vpn")
    tap("explain_continue", scroll=False)
    check("Android asks for the VPN", wait_for(text="(?i)connection request|vpn connection"))
    shot("03_android_asks_vpn")
    tap(text="^OK$", scroll=False)
    if wait_for(text="(?i)allow.*notifications", timeout=10):
        shot("04_android_asks_notifications")
        tap("permission_allow_button", scroll=False)
    check("the VPN comes up", wait_until(vpn_is_up))
    check("the screen says apps are cut off", wait_for(text="Apps are cut off"), screen_text())
    pause(1.5)
    shot("05_apps_cut_off")

    check("WhatsApp is cut off", not reaches(whatsapp))
    check("WhatsApp is cut off from the wider internet too", not reaches(whatsapp, "example.com", 80, "HTTP/1"))
    check("Google Play services (alerts) are cut off", not reaches(play))
    check("Chrome still reaches the internet", reaches(chrome))
    check("Chrome still reaches the wider internet", reaches(chrome, "example.com", 80, "HTTP/1"))
    check("Android itself still reaches the internet", reaches("1000"))
    now = size()
    pause(3)
    check("WhatsApp's open line went dead at once", size() == now, f"{now} then {size()}")
    note = sh("dumpsys notification --noredact | grep -A25 'pkg=com.sanjoyingti.sleep' | grep 'android.title'")
    check("a reminder is in the notification shade", "Apps are cut off" in note, note)


@section("Surfing in Chrome while everything else is cut off")
def surf():
    sh("echo '_ --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line; "
       "chmod 644 /data/local/tmp/chrome-command-line; am set-debug-app --persistent com.android.chrome")
    sh("am start -a android.intent.action.VIEW -d http://example.com com.android.chrome")
    if wait_for(text="^No thanks$", timeout=12):
        tap(text="^No thanks$", scroll=False)
    page = wait_for(text="(?i)example domain|example\\.com", timeout=45)
    pause(2)
    shot("05b_surfing")
    check("Chrome opens a web page", page, screen_text()[:400])
    sh("am clear-debug-app; am force-stop com.android.chrome")


@section("A new app installed meanwhile")
def new_app():
    open_app()
    to_top()
    check("a stand-in for Messenger installs", "Success" in install(make_stand_in(MESSENGER, "Messenger")))
    awake(MESSENGER)
    messenger = uid(MESSENGER)
    check("it is cut off within a few seconds", wait_until(lambda: not reaches(messenger), 25))
    check("Chrome was not disturbed", reaches(uid("com.android.chrome")))
    check("the open screen names it as well", wait_for(text="WhatsApp, Messenger"), screen_text())


@section("Choosing apps")
def choose():
    open_app()
    to_top()
    tap("choose_apps")
    check("the list opens", wait_for("search"))
    pause(2)
    shot("06_app_list")
    tap("search", scroll=False)
    sh("input text whats")
    pause(1)
    n = wait_for(f"app_{WHATSAPP}")
    check("search finds WhatsApp, switched off", n and n.get("checked") == "false", n)
    shot("07_app_search")
    tap(f"app_{WHATSAPP}", scroll=False)
    check("switched on, WhatsApp gets internet back", wait_until(lambda: reaches(uid(WHATSAPP)), 15))
    check("Messenger stays cut off", not reaches(uid(MESSENGER)))
    tap(f"app_{WHATSAPP}", scroll=False)
    check("switched off again, WhatsApp is cut off again", wait_until(lambda: not reaches(uid(WHATSAPP)), 15))
    sh("input keyevent BACK")
    pause(1)
    if find("search"):
        sh("input keyevent BACK")
    check("back returns to the main screen", wait_for("switch_apps"))


@section("After a restart of the phone")
def restart():
    fresh_log()
    adb("reboot")
    time.sleep(10)
    adb("wait-for-device", timeout=400)
    wait_until(lambda: sh("getprop sys.boot_completed") == "1", 400)
    adb("root")
    time.sleep(3)
    adb("wait-for-device")
    sh("wm dismiss-keyguard; input keyevent 82; logcat -G 16M")
    check("apps are cut off again without opening the app", wait_until(vpn_is_up, 90))
    check("WhatsApp is cut off after the restart", wait_until(lambda: not reaches(uid(WHATSAPP)), 30))
    check("Chrome has internet after the restart", wait_until(lambda: reaches(uid("com.android.chrome")), 40))
    pause(20)  # The virtual phone is busy for a while after starting.
    open_app()
    check("the switch shows it", is_on("switch_apps"))


@section("Giving apps internet back")
def give_back():
    open_app()
    to_top()
    tap("switch_apps")
    check("the VPN goes away", wait_until(lambda: not vpn_is_up()))
    check("WhatsApp reaches the internet again", wait_until(lambda: reaches(uid(WHATSAPP))))
    check("the screen says everyone can reach you", wait_for(text="Everyone can reach you"), screen_text())
    note = sh("dumpsys notification --noredact | grep -A25 'pkg=com.sanjoyingti.sleep' | grep 'android.title'")
    check("the reminder is gone", "Apps are cut off" not in note, note)


@section("Switching it off from Android's own VPN page")
def revoke():
    open_app()
    to_top()
    tap("switch_apps")
    check("it goes on again without a question", wait_until(vpn_is_up))
    sh(f"appops set {PKG} ACTIVATE_VPN ignore; am force-stop {PKG}")
    pause(3)
    open_app()
    check("without permission the app does not claim to cut off apps", not is_on("switch_apps"), screen_text())
    check("the VPN is really gone", not vpn_is_up())
    check("it tells what happened", wait_for(text="Everyone can reach you"), screen_text())


@section("Busy")
def busy():
    check("a contact is saved", add_friend())
    rang, declined = ring(CALLER)
    check("before: a call rings", rang and not declined, f"rang={rang} declined={declined}")
    open_app()
    to_top()
    tap("switch_calls")
    check("the app explains the questions first", wait_for("explain_continue"))
    shot("08_explains_busy")
    tap("explain_continue", scroll=False)
    check("Android asks for the caller ID app", wait_for(text="(?i)caller id"))
    shot("09_android_asks_caller_id")
    tap(text="^Sanjoy ingti sleep$", scroll=False)
    pause(1)
    tap(text="(?i)set as default", scroll=False)
    check("Android asks for contacts", wait_for(text="(?i)access your contacts"))
    shot("10_android_asks_contacts")
    tap("permission_deny_button", scroll=False)

    check("without contacts it says so", wait_for(text="Contacts can still call"), screen_text())
    shot("11_contacts_can_still_call")
    rang, declined = ring(CALLER)
    check("a stranger is declined", declined and not rang, f"rang={rang} declined={declined}")
    rang, declined = ring(FRIEND)
    check("a contact still rings, as the screen says", rang and not declined, f"rang={rang} declined={declined}")

    open_app()
    tap("fix_contacts")
    wait_for(text="(?i)access your contacts")
    tap("permission_allow_button", scroll=False)
    check("with contacts it says calls are stopped", wait_for(text="Phone calls are stopped"), screen_text())
    to_top()
    shot("12_calls_stopped")
    for number, who in ((CALLER, "a stranger"), (FRIEND, "a contact")):
        rang, declined = ring(number)
        check(f"{who} is declined before the phone rings", declined and not rang, f"rang={rang} declined={declined}")
    log = sh("content query --uri content://call_log/calls --projection number:type")
    check("declined calls are listed in the call history", re.search(rf"number={FRIEND}, type=[56]", log), log[-600:])
    note = sh("dumpsys notification --noredact | grep -A25 'pkg=com.sanjoyingti.sleep' | grep 'android.title'")
    check("a reminder is in the notification shade", "Phone calls are stopped" in note, note)


@section("Both together")
def both():
    sh(f"appops set {PKG} ACTIVATE_VPN allow")
    open_app()
    to_top()
    tap("switch_apps")
    check("the screen says nobody can call you", wait_for(text="Nobody can call you"), screen_text())
    pause(1.5)
    shot("13_nobody_can_call_you")
    check("Chrome still works", reaches(uid("com.android.chrome")))
    rang, declined = ring(FRIEND)
    check("a call is declined with apps cut off as well", declined and not rang)
    tap("switch_apps")


@section("Letting calls in again")
def calls_back():
    open_app()
    to_top()
    tap("switch_calls")
    check("the screen says everyone can reach you", wait_for(text="Everyone can reach you"), screen_text())
    rang, declined = ring(CALLER)
    check("a call rings again", rang and not declined, f"rang={rang} declined={declined}")


@section("Setting up \"Switched off\"")
def set_up():
    open_app()
    to_top()
    tap("mode_switched_off")
    check("it says what the app does", wait_for(text="The app switches .* off for you"), screen_text())
    shot("14_switched_off")
    tap("switch_calls")
    check("the page with what the app needs opens", wait_for("allow_phone"))
    shot("15_setup")
    tap("allow_phone", scroll=False)
    wait_for(text="(?i)make and manage phone calls")
    shot("15_android_asks_phone")
    tap("permission_allow_button", scroll=False)
    check("phone access is ticked", wait_for("allow_phone", gone=True))
    tap("open_accessibility", scroll=False)
    pause(3)
    check("Android's accessibility page opens", in_front("com.android.settings"))
    shot("15_accessibility")
    sh("input keyevent BACK")
    pause(1.5)
    check("back without it, the app explains the restricted setting", wait_for("open_app_info"), screen_text())
    shot("15_setup_restricted")


def inside():
    """What the app has written down, and what Android thinks of the SIM. For finding out what went wrong."""
    print("  ", sh("getprop gsm.sim.state"), sims(),
          re.findall(r'"(\w+)"(?: value="|>)([^"<]*)', root(f"cat /data/data/{PKG}/shared_prefs/sleep.xml")), flush=True)


SERVICE = f"{PKG}/{PKG}.calls.SimSwitchService"


def allow_accessibility():
    """What a person does on Android's accessibility page."""
    sh(f"settings put secure enabled_accessibility_services {SERVICE}; settings put secure accessibility_enabled 1")


def choose_shortcut():
    """What a person chooses once: holding both volume buttons switches accessibility on for this app."""
    sh(f"settings put secure accessibility_shortcut_target_service {SERVICE}; "
       "settings put secure accessibility_shortcut_dialog_shown 1")


def may_press():
    """Whether the app may press things now."""
    # Android writes the name of the service down in a long or in a short way.
    return f"{PKG}/" in sh("settings get secure enabled_accessibility_services")


def payments_work():
    """Google Pay does not let anyone pay while an app from outside the Play Store may press things."""
    said = root(f"CLASSPATH={TOOLS} app_process / PayCheck")
    if "that is all" not in said:
        print("  ", said[-500:], flush=True)
    return "that is all" in said and PKG not in said


def allow():
    """The app asks for this each time it has to press something."""
    if not wait_for(text="Hold both volume buttons for 3 seconds"):
        raise AssertionError("the app does not ask to be allowed")
    # From here on without reading the screen: that would switch accessibility off again for a moment.
    sh("input keycombination -t 3500 VOLUME_UP VOLUME_DOWN")


def until_back(seconds=60):
    """Waits until the app has done its work and is on the screen again."""
    wait_until(says_so_on_top, 20)
    done = wait_until(lambda: in_front(MAIN) and not says_so_on_top(), seconds)
    pause(2)
    return done


def switch_calls():
    """Taps the switch, and allows the app to press what is needed unless it still may."""
    to_top()
    asks = not may_press()
    tap("switch_calls")
    if asks:
        allow()


def reminders():
    return sh("dumpsys notification --noredact | grep -A25 'pkg=com.sanjoyingti.sleep' | grep 'android.title'")


@section("Switched off, on Android's own SIM page")
def android_page():
    make_samsung_pages()
    print("  SIMs:", sims())
    check("before: the SIM is on", sim_is_on())
    # The long way, as someone does it who uses this for the first time.
    tap("open_accessibility")
    pause(3)
    tap(text="^Sanjoy ingti sleep$")
    pause(1.5)
    tap(text="^Use Sanjoy ingti sleep$")
    wait_for(text="^Allow$")
    shot("15_android_asks_accessibility")
    tap(text="^Allow$", scroll=False)
    # From here on without reading the screen: that would switch accessibility off again for a moment.
    film("16_going_off", 12)
    check("once it is allowed, the SIM goes off by itself", wait_until(lambda: not sim_is_on(), 60), sims())

    # The virtual phone notes that the SIM is off, but unlike a real one it goes on listing it as on.
    check("the app comes back by itself", wait_until(lambda: in_front(f"{PKG}/.MainActivity"), 90))
    pause(2)
    if find("permission_allow_button"):
        tap("permission_allow_button", scroll=False)
    check("what Android does not confirm is not claimed", wait_for(text="The .* SIM is still on"), screen_text())
    check("the reminder does not claim it either", "Your SIMs are switched off" not in reminders(), reminders())
    shot("17_not_confirmed")
    sim_tool("power", "true")
    print("  ", sims())
    to_top()
    tap("switch_calls")
    check("the SIM is on, so nothing has to be pressed, and everyone can reach you",
          wait_for(text="Everyone can reach you", timeout=40), screen_text())
    check("payments work", payments_work())
    choose_shortcut()


def page_log():
    return adb("logcat", "-d", "-s", "SimPage:*")


def fresh_log():
    """Starts a new log. The old one is kept, to look for crashes in the end."""
    with open(f"{OUT}/logcat.txt", "a") as f:
        f.write(adb("logcat", "-b", "crash,main,system", "-d", timeout=120) + "\n")
    adb("logcat", "-c")


def says_so_on_top():
    """Whether the app's own line is on the screen, above whatever else is."""
    return "ty=ACCESSIBILITY_OVERLAY" in sh("dumpsys window windows")


def screen_is_on():
    return "Awake" in sh("dumpsys power | grep mWakefulness=")


@section("Switched off, on Samsung's SIM page")
def samsung_page():
    check("the copy of Samsung's SIM page installs", "Success" in install(make_samsung_pages()))
    fresh_log()
    open_app()
    to_top()
    tap("mode_switched_off")
    switch_calls()
    film("20_samsung_off", 8)
    check("it presses the switch of SIM 1 and says yes", wait_until(lambda: "SIM 1 off" in page_log(), 40), page_log())
    asks = "GrantPermissionsActivity"
    back = wait_until(lambda: in_front(f"{PKG}/.MainActivity") or in_front(asks), 40)
    pause(2)
    if in_front(asks):
        # Android's question about notifications, for someone who has not switched on anything before.
        shot("20_asks_notifications")
        tap("permission_allow_button", scroll=False)
    check("the app comes back by itself", back and in_front(f"{PKG}/.MainActivity"))
    inside()
    check("the screen says that the SIM is off", wait_for(text="The .* SIM is off"), screen_text())
    check("it says that phone calls are stopped", wait_for(text="Phone calls are stopped"), screen_text())
    to_top()
    shot("21_samsung_off")
    check("the internet still works", reaches(uid("com.android.chrome")))
    check("payments work while the SIM is off", payments_work())
    check("a reminder says that the SIMs are off", "Your SIMs are switched off" in reminders(), reminders())

    # This time with the button on the reminder. The SIM needs longer than the phone waits before it
    # switches the screen off.
    sh("settings put global sim_page_seconds 25; svc power stayon false; settings put system screen_off_timeout 15000")
    sh(f"am start -W -a com.sanjoyingti.sleep.LET_CALLS_IN -n {PKG}/.MainActivity")
    allow()
    film("22_samsung_on", 8)
    check("the button on the reminder switches it on again", wait_until(lambda: "SIM 1 on" in page_log(), 40), page_log())
    check("a line on the screen says what is going on", says_so_on_top())
    pause(18)
    check("the screen stays on until it is done", screen_is_on())
    check("the app comes back again", wait_until(lambda: in_front(f"{PKG}/.MainActivity"), 40))
    check("the line is gone", wait_until(lambda: not says_so_on_top(), 5))
    sh("settings delete global sim_page_seconds; svc power stayon true; settings put system screen_off_timeout 1800000")
    inside()
    check("the screen says everyone can reach you", wait_for(text="Everyone can reach you", timeout=30), screen_text())
    check("the reminder is gone", "SIM" not in reminders(), reminders())
    log = page_log()
    check("every press was needed and right", re.findall("SimPage *: (.*)", log) == ["SIM 1 off", "SIM 1 on"], log)
    rang, declined = ring(CALLER)
    check("a call rings again", rang and not declined, f"rang={rang} declined={declined}")

    # A page on which the SIM never changes.
    sh("settings put global sim_page_stubborn 1")
    open_app()
    switch_calls()
    pause(70)
    check("the app comes back when it does not work", wait_until(lambda: in_front(f"{PKG}/.MainActivity"), 40))
    check("it says that the SIM is still on", wait_for(text="The .* SIM is still on"), screen_text())
    check("it says why", wait_for(text="did not change in time"), screen_text())
    check("it offers to try again", wait_for("try_again"))
    shot("23_stuck")
    sh("settings delete global sim_page_stubborn")
    adb("uninstall", SIM_PAGE)
    to_top()
    tap("switch_calls")
    check("switched off, everything is normal again", wait_for(text="Everyone can reach you", timeout=40), screen_text())


MAIN = f"{PKG}/.MainActivity"
def pressed():
    """What the app has pressed on the copies of Samsung's pages."""
    return re.findall(r"SimPage *: (.*)", page_log())


def at_work_until_done(name, seconds=120):
    """The app's own line is on the screen for as long as it is at work."""
    started = wait_until(says_so_on_top, 20) and may_press()
    film(name, 14)
    asks = "GrantPermissionsActivity"  # About notifications, for someone who has not switched on anything before.
    done = wait_until(lambda: (in_front(MAIN) or in_front(asks)) and not says_so_on_top(), seconds)
    pause(2)
    if in_front(asks):
        tap("permission_allow_button", scroll=False)
    return started and done


def let_calls_in():
    """The button on the reminder."""
    sh(f"am start -W -a com.sanjoyingti.sleep.LET_CALLS_IN -n {MAIN}")


def with_jio():
    """The copies of Samsung's pages, and Jio as the SIM in the phone."""
    said = install(make_samsung_pages())
    sim_tool("name", "Jio")
    sh("settings put global sim_page_first Jio\\ True5G")
    return "Success" in said


def without_jio():
    sim_tool("name", "T-Mobile")
    sh("settings delete global sim_page_first; settings delete global points_look")
    adb("uninstall", SIM_PAGE)


@section("Not reachable")
def not_reachable():
    check("the copies of Samsung's pages install", with_jio())
    fresh_log()
    open_app()
    to_top()
    tap("mode_not_reachable")
    check("it says what happens to Jio", wait_for(text="The app switches Jio off for you"), screen_text())
    shot("30_ready")
    switch_calls()
    check("the app does its work and comes back", at_work_until_done("31_there"), pressed())
    check("only Jio's switch was pressed", pressed() == ["SIM 1 off"], pressed())
    inside()
    check("the screen says that Jio is off", wait_for(text="The Jio SIM is off"), screen_text())
    check("it says that phone calls are stopped", wait_for(text="Phone calls are stopped"), screen_text())
    check("it says what callers hear, and where the internet comes from",
          wait_for(text="hear that you're not reachable or switched off. Wi-Fi gives you internet"), screen_text())
    shot("32_done")
    check("a reminder says so", "Jio is switched off" in reminders(), reminders())
    check("the internet still works", reaches(uid("com.android.chrome")))
    check("payments work while Jio is off", payments_work())

    fresh_log()
    let_calls_in()
    check("it says what is to be allowed and why", wait_for(text="Google Pay and other payment apps don't work while it's on"),
          screen_text())
    shot("33_asks")
    allow()
    check("from the reminder, Jio comes back", at_work_until_done("34_back"), pressed())
    check("only its switch was pressed", pressed() == ["SIM 1 on"], pressed())
    inside()
    check("the screen says everyone can reach you", wait_for(text="Everyone can reach you"), screen_text())
    check("the reminder is gone", "Jio" not in reminders() and "SIM" not in reminders(), reminders())
    rang, declined = ring(CALLER)
    check("a call rings again", rang and not declined, f"rang={rang} declined={declined}")
    check("payments work again", payments_work())


@section("Not reachable, by hand")
def by_hand():
    """Without the permission. The switch is pressed the way a person does it."""
    with_jio()
    fresh_log()
    open_app()
    to_top()
    tap("mode_not_reachable")
    to_top()
    tap("switch_calls")
    check("it can be done by hand as well", wait_for(text="On the phone's SIM page, switch Jio off, then come back here"), screen_text())
    tap("by_hand")
    pause(2)
    check("the phone's SIM page opens", in_front(SIM_PAGE))
    shot("35_by_hand")
    tap("switch_widget", scroll=False)
    tap("button1", scroll=False)
    pause(4)
    sh("input keyevent BACK")
    check("the app has pressed nothing itself", pressed() == ["SIM 1 off"] and not may_press(), pressed())
    # Unlike a real phone, the virtual one goes on listing a SIM that is off. So here nothing has changed for the app.
    check("the app goes by what Android says", wait_for(text="The Jio SIM is still on"), screen_text())
    to_top()
    shot("36_by_hand_not_done")
    to_top()
    tap("switch_calls")
    check("and does not ask to switch on what is on", wait_for(text="Everyone can reach you", timeout=30), screen_text())
    without_jio()


def left_by_12(stopped, old="Jio 4G"):
    """The phone and the app the way version 1.2 has left them with "Not reachable" on, or on the way back."""
    sh(f"am force-stop {PKG}; am force-stop {SIM_PAGE}")
    sh(f"am start -W -n {SIM_PAGE}/.PointListActivity --ez {'left' if old else 'swallowed'} true")
    pause(1)
    sh("input keyevent HOME")
    with open(f"{OUT}/left.xml", "w") as f:
        f.write(f"""<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <set name="lineNames"><string>0:Jio</string></set><string name="callMode">NOT_REACHABLE</string>
    <boolean name="callsStopped" value="{str(stopped).lower()}" /><string name="quietPoint">SELECTED</string>
    <string name="oldPoint">{old}</string><boolean name="reconnect" value="false" /><long name="jioCallAt" value="5" />
    <boolean name="askedNotifications" value="true" /><boolean name="appsCut" value="false" />
</map>""")
    adb("push", f"{OUT}/left.xml", "/data/local/tmp/left.xml")
    sh(f"cat /data/local/tmp/left.xml > /data/data/{PKG}/shared_prefs/sleep.xml")
    fresh_log()
    open_app()


@section("Cleaning up after version 1.2")
def clean_up():
    with_jio()
    for look in (16, 15):
        sh(f"settings put global points_look {look}")
        left_by_12(stopped=True)
        check("it says that the old access point is not back", wait_for(text="Jio's old access point is not back yet"), screen_text())
        to_top()
        shot(f"37_{look}_left")
        tap("try_again")
        allow()
        check("the app does its work and comes back", at_work_until_done(f"38_{look}_clean"), pressed())
        check("the access point goes, and then Jio",
              pressed() == ["APN select Jio 4G", "APN delete Quiet", "SIM 1 off"], pressed())
        check("the screen says that Jio is off", wait_for(text="The Jio SIM is off"), screen_text())
        fresh_log()
        open_app()
        switch_calls()
        check("Jio comes back", until_back(90) and pressed() == ["SIM 1 on"], pressed())
        check("everyone can reach you", wait_for(text="Everyone can reach you"), screen_text())

    left_by_12(stopped=False)
    check("it says that calls are not back", wait_for(text="Calls are not back yet"), screen_text())
    to_top()
    tap("try_again")
    allow()
    check("the app puts everything back", until_back(120), pressed())
    check("every press was needed and right",
          pressed() == ["APN select Jio 4G", "APN delete Quiet", "SIM 1 off", "SIM 1 on"], pressed())
    check("everyone can reach you", wait_for(text="Everyone can reach you"), screen_text())

    # The access point was typed in by hand before, and Android had mixed it into Jio's own.
    left_by_12(stopped=False, old="")
    to_top()
    tap("try_again")
    allow()
    check("Jio's own access point comes back by resetting the list", until_back(120)
          and pressed() == ["APN reset", "APN select Jio 4G", "SIM 1 off", "SIM 1 on"], pressed())
    without_jio()


@section("Giving the permission back")
def permission():
    """Payment apps do not work while the app may press things, so it keeps that no longer than it has to."""
    with_jio()
    open_app()
    to_top()
    tap("mode_not_reachable")
    allow_accessibility()
    check("allowed without a need, it gives the permission back after a while", wait_until(lambda: not may_press(), 150))
    allow_accessibility()
    pause(50)
    check("but not before there was time to tap the switch", may_press())
    fresh_log()
    switch_calls()
    check("then it does not ask any more", at_work_until_done("43_allowed_before"), pressed())
    check("only the right switch was pressed", pressed() == ["SIM 1 off"], pressed())
    check("payments work as soon as it is done", payments_work())
    open_app()
    switch_calls()
    check("and back", until_back(90) and payments_work(), pressed())

    # A SIM page on which nothing changes.
    sh("settings put global sim_page_stubborn 1")
    open_app()
    switch_calls()
    check("the app gets stuck", until_back(100) and reach("try_again"), screen_text())
    check("it says why", wait_for(text="the Jio SIM did not change in time"), screen_text())
    check("payments work even then", payments_work())
    sh("settings delete global sim_page_stubborn")
    fresh_log()
    to_top()
    tap("try_again")
    allow()
    check("trying again works", at_work_until_done("44_try_again") and pressed() == ["SIM 1 off"], pressed())

    # The user sees what the app wants to be allowed, and changes their mind.
    open_app()
    to_top()
    tap("switch_calls")
    check("the page opens", wait_for("open_accessibility"))
    sh("input keyevent BACK")
    check("without it, the app says that calls are not back", wait_for(text="Calls are not back yet"), screen_text())
    to_top()
    shot("45_not_allowed")
    fresh_log()
    tap("try_again")
    allow()
    check("it can be made up for", at_work_until_done("46_carry_on") and pressed() == ["SIM 1 on"], pressed())
    check("everyone can call again", wait_for(text="Everyone can reach you"), screen_text())
    check("and payments work", payments_work())
    without_jio()
    tap("mode_busy")


# --- cutting only the calls, for which the app sets itself up ----------------------------------

POINTS = "content://telephony/carriers"
KEEPER = "sanjoy_ingti_sleep_keeper"
PIN = "1234"


def keeper():
    """The number of the process that helps the app, as long as it runs."""
    return sh(f"pidof {KEEPER}")


def stop_keeper():
    """What happens to it when the phone restarts, or when USB debugging is switched off."""
    root(f"kill -9 $(pidof {KEEPER})")
    return wait_until(lambda: not keeper(), 10)


def be(who):
    """In the second half the test has no more rights than a computer on the cable. Otherwise the app's helper,
    which the phone's debugging starts, would be root as well."""
    adb(who)
    time.sleep(4)
    adb("wait-for-device")


def demand_keys():
    """A real phone only lets those in over debugging whose key it knows. The virtual one lets everyone in, until it is
    told not to. Its debugging has to start anew to notice."""
    with open(os.path.expanduser("~/.android/adbkey.pub")) as f:
        key = f.read().strip()
    file = "/data/misc/adb/adb_keys"
    root(f"mkdir -p /data/misc/adb; grep -qs '{key[:80]}' {file} || echo '{key}' >> {file}; "
         f"chown system:shell {file}; chmod 640 {file}; restorecon {file}")
    # Nothing may change this property once the phone runs, so its value is changed right where it is kept. That is
    # 92 bytes before the name.
    name = "ro.adb.secure"
    for area in root(f"grep -l {name} /dev/__properties__/* 2>/dev/null").split():
        at = re.search(r"^(\d+):", root(f"grep -abo {name} {area}"))
        if at and "properties__/property_info" not in area:
            root(f"[ \"$(dd if={area} bs=1 skip={int(at[1]) - 92} count=1 2>/dev/null)\" = 0 ] && "
                 f"printf 1 | dd of={area} bs=1 seek={int(at[1]) - 92} conv=notrunc 2>/dev/null")
    print("  the phone asks for keys:", sh(f"getprop {name}"), flush=True)


def focus():
    return sh("dumpsys window | grep mCurrentFocus")


def subscription():
    """Android's number for the SIM. Only root may look it up, so it is kept for when the test is not root."""
    global known_subscription
    known_subscription = sims()[0][0] if sims() else known_subscription
    return known_subscription


known_subscription = None


def points():
    """The access points of the SIM: name, access point, what for, kinds of network."""
    said = sh(f"content query --uri {POINTS}/sim_apn_list/filtered/subId/{subscription()} "
              "--projection name:apn:type:network_type_bitmask:edited")
    return re.findall(r"name=(.*?), apn=(.*?), type=(.*?), network_type_bitmask=(\d+), edited=(\d+)", said)


JIO_POINTS = [("Jio 4G", "jionet", "default,supl", "0", "0"), ("JIO IMS", "ims", "ims", "0", "0")]


def reset_points():
    """What Reset to default does on the phone's page for access points."""
    sh(f"content delete --uri {POINTS}/restore/subId/{subscription()}")


def with_jio_points():
    """Access points like those of a Jio SIM: one for internet, and one that is only for calls."""
    reset_points()
    pause(3)
    old = re.findall(r"_id=(\d+)", sh(f"content query --uri {POINTS}/sim_apn_list/filtered/subId/{subscription()} --projection _id"))
    for name, apn, kind, _, _ in JIO_POINTS:
        sh(f"content insert --uri {POINTS} --bind name:s:'{name}' --bind apn:s:{apn} --bind type:s:{kind} "
           "--bind numeric:s:310260 --bind mcc:s:310 --bind mnc:s:260 --bind protocol:s:IPV4V6 "
           "--bind roaming_protocol:s:IPV4V6 --bind carrier_enabled:i:1 --bind edited:i:0")
    for row in old:
        sh(f"content delete --uri {POINTS}/{row}")
    pause(6)
    return points() == JIO_POINTS


def ask_for_calls():
    """Has the phone want its connection for calls. The virtual phone manages one connection at a time, so
    mobile internet is off for that and Wi-Fi gives internet."""
    sh("svc wifi enable; svc data disable")
    stop_asking_for_calls()
    pause(6)
    subprocess.Popen(["adb", "shell", f"su 1000 sh -c 'CLASSPATH={TOOLS} exec app_process / CallsNetwork 3000' "
                      "> /data/local/tmp/calls.txt 2>&1"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return wait_until(calls_can_come, 40)


def stop_asking_for_calls():
    root("pkill -f [C]allsNetwork; rm -f /data/local/tmp/calls.txt")  # The brackets keep it from finding itself.


def calls_can_come():
    """Whether the phone has its connection for calls."""
    said = [l for l in root("cat /data/local/tmp/calls.txt").splitlines() if l.startswith("calls ")]
    return bool(said) and " on " in said[-1]


def is_cut(seconds=60):
    # The second one is there instead of a tick once a call has got through all the same.
    return reach(text="The calls to Jio are cut|gentle way isn't enough", timeout=seconds)


def cut():
    """Switches it on, and says yes to whatever is asked the first time."""
    if points() != JIO_POINTS:
        with_jio()
        with_jio_points()
    open_app()
    to_top()
    tap("mode_not_reachable")
    tap("way_calls")
    to_top()
    tap("switch_calls")
    if wait_for("explain_continue", timeout=4):
        tap("explain_continue", scroll=False)
    if wait_for(text="Hold both volume buttons", timeout=4):
        allow()
        until_back(120)
    return is_cut(90)


def mobile_internet():
    """Android's number for the mobile internet connection. It is another one after each new connection."""
    found = [l for l in sh("dumpsys connectivity").splitlines() if "NetworkAgentInfo{" in l and "INTERNET" in l and "MOBILE" in l]
    return re.findall(r"network\{(\d+)\}", " ".join(found))


@section("The app sets itself up, on the phone's real settings pages")
def self_setup():
    check("the test has no more rights than a computer on the cable", sh("id -un") == "shell", sh("id"))
    check("the phone only lets those in whose key it knows", sh("getprop ro.adb.secure") == "1", sh("getprop | grep adb"))
    check("Jio's access points are there", with_jio() and with_jio_points(), points())
    # Nobody has ever had developer options on this phone. The user has a PIN and is not on Wi-Fi.
    sh(f"settings put global development_settings_enabled 0; svc wifi disable; svc data enable; locksettings set-pin {PIN}")
    # Apps are cut off already, and that is not to stand in the way.
    open_app()
    to_top()
    if not is_on("switch_apps"):
        tap("switch_apps")
        if wait_for("explain_continue", timeout=5):
            tap("explain_continue", scroll=False)
            if wait_for(text="^OK$", timeout=8):
                tap(text="^OK$", scroll=False)
    check("apps are cut off", wait_until(vpn_is_up, 20))

    to_top()
    tap("mode_not_reachable")
    n = wait_for("way_sim")
    check("at first the SIM goes off, as before", n and n.get("checked") == "true", n)
    tap("way_calls")
    check("it says what does not work meanwhile", wait_for(text="maybe not even emergency calls"), screen_text())
    to_top()
    shot("50_way")
    tap("switch_calls")
    check("before anything is changed, the app says what else stops",
          wait_for(text="Emergency calls like 112 may fail too"), screen_text())
    shot("51_before")
    tap(text="^Not now$", scroll=False)
    check("not now means not now", not is_on("switch_calls") and points() == JIO_POINTS, points())
    tap("switch_calls")
    tap("explain_continue", scroll=False)
    check("the app asks for Wi-Fi", wait_for("open_wifi"), screen_text())
    shot("52_wifi")
    check("it says what stays changed on the phone", reach(text="USB debugging are switched on and stay on"), screen_text())
    to_top()
    tap("open_wifi")
    pause(2)
    shot("52_wifi_page")
    sh("svc wifi enable")
    pause(8)
    sh("input keyevent BACK")
    pause(1)
    if not find(text="Hold both volume buttons"):
        open_app()
    check("then to be allowed to press", wait_for(text="Hold both volume buttons for 3 seconds"), screen_text())
    shot("53_allow")

    fresh_log()
    allow()
    # From here on without reading the screen: that would switch accessibility off again for a moment.
    asked = wait_until(lambda: "ConfirmLock" in focus() or "Credential" in focus() or "Biometric" in focus(), 60)
    check("the app gets as far as the PIN", asked, focus())
    pause(2)
    shot("54_pin")
    sh(f"input text {PIN}; input keyevent ENTER")
    for i in range(20):
        shot(f"55_setting_up_{i:02}")
        if keeper():
            break
        pause(1)
    check("the app's helper runs", wait_until(keeper, 120), sh("ps -A | grep -i sanjoy"))
    print("  ", sh(f"ps -AZ | grep {KEEPER}"), flush=True)
    check("it has the rights of a computer on the cable, and no more",
          re.search(rf"u:r:shell:s0 +shell .*{KEEPER}", sh(f"ps -AZ | grep {KEEPER}")), sh(f"ps -AZ | grep {KEEPER}"))
    check("the app comes back by itself", wait_until(lambda: in_front(MAIN) and not says_so_on_top(), 60))
    check("payments work, because the app has given its permission back", wait_until(payments_work, 20))
    check("wireless debugging is off again", sh("settings get global adb_wifi_enabled") == "0")
    check("the calls to Jio are cut", is_cut() and points()[1][1] == "ims.sleep-off", (screen_text(), points()))
    to_top()
    shot("56_cut")
    sh(f"locksettings clear --old {PIN}")

    # Away from home: no Wi-Fi any more.
    sh("svc wifi disable")
    pause(45)
    check("the helper goes on without Wi-Fi", keeper(), sh("ps -A | grep -i sanjoy"))
    open_app()
    to_top()
    tap("switch_calls")
    check("calls can be let in without Wi-Fi", wait_until(lambda: points() == JIO_POINTS, 60), points())
    to_top()
    tap("switch_calls")
    check("and cut again", is_cut() and points()[1][1] == "ims.sleep-off", points())
    to_top()
    tap("switch_calls")
    wait_until(lambda: points() == JIO_POINTS, 60)
    to_top()
    if is_on("switch_apps"):
        tap("switch_apps")
    check("everything is as before", wait_for(text="Everyone can reach you"), screen_text())
    sh("svc wifi enable")


@section("Not reachable, with Jio's internet on")
def keep_internet():
    with_jio()
    check("Jio's access points are there", with_jio_points(), points())
    check("the phone has its connection for calls", ask_for_calls(), root("cat /data/local/tmp/calls.txt"))
    fresh_log()
    check("the calls to Jio are cut", cut(), screen_text())
    check("the phone has lost its connection for calls", wait_until(lambda: not calls_can_come(), 5),
          root("cat /data/local/tmp/calls.txt"))
    check("only the access point for calls was changed",
          points()[0] == JIO_POINTS[0] and points()[1][:4] == ("JIO IMS", "ims.sleep-off", "ims", "8192"), points())
    check("the SIM stays on", sim_is_on(), sims())
    check("no SIM was pressed, and payments work", payments_work() and pressed() == [], pressed())
    check("a reminder says so", wait_until(lambda: "Calls to Jio are cut" in reminders(), 5), reminders())
    to_top()
    shot("60_cut")
    check("it asks to be checked with a call", reach("cut_works"), screen_text())
    tap("cut_works")
    check("once checked, it does not ask again", wait_for("cut_works", gone=True))
    to_top()
    shot("61_checked")

    let_calls_in()
    check("the button on the reminder lets calls in again", wait_for(text="Everyone can reach you", timeout=60), screen_text())
    check("the access points are exactly as before", points() == JIO_POINTS, points())
    check("the phone has its connection for calls again", wait_until(calls_can_come, 30), root("cat /data/local/tmp/calls.txt"))
    check("the reminder is gone", wait_until(lambda: not reminders(), 5), reminders())

    # Changing one's mind while the app is at it.
    for seconds in (0.3, 1, 2, 3):
        to_top()
        x, y = centre(wait_for("switch_calls"))
        sh(f"input tap {x} {y}; sleep {seconds}; input tap {x} {y}")
        check(f"on, and off again after {seconds} s",
              wait_for(text="Everyone can reach you", timeout=60) and wait_until(lambda: points() == JIO_POINTS, 30)
              and wait_until(calls_can_come, 30) and not is_on("switch_calls"),
              (screen_text(), points(), root("cat /data/local/tmp/calls.txt")))

    # Now with Jio's own internet.
    stop_asking_for_calls()
    sh("svc wifi disable; svc data enable")
    check("mobile internet is there", wait_until(mobile_internet, 60), sh("dumpsys connectivity | grep NetworkAgentInfo"))
    pause(5)
    before = mobile_internet()
    fresh_log()
    open_app()
    to_top()
    tap("switch_calls")
    check("cut again without a question", is_cut(), screen_text())
    pause(8)
    check("the mobile internet went on without a break", before and mobile_internet() == before, (before, mobile_internet()))
    check("and works without Wi-Fi", reaches(uid("com.android.chrome")) and "wlan0" not in sh("ip route"), sh("ip route"))
    to_top()
    tap("switch_calls")
    check("back again", wait_for(text="Everyone can reach you", timeout=60) and points() == JIO_POINTS, points())
    check("still the same connection", before and mobile_internet() == before, (before, mobile_internet()))
    sh("svc wifi enable")


@section("Not reachable, when the app's helper has gone")
def helper_gone():
    with_jio()
    with_jio_points()
    ask_for_calls()
    check("cut", cut(), screen_text())
    # The user has switched the developer options off for a bank app, and that ends the helper.
    sh("settings put global development_settings_enabled 0; input keyevent HOME")
    check("the helper is gone", stop_keeper())
    pause(3)
    open_app()
    check("the calls stay cut", is_cut() and points()[1][1] == "ims.sleep-off", points())
    pause(5)
    check("as long as nobody asks for anything, the developer options stay off",
          sh("settings get global development_settings_enabled") == "0" and not keeper())
    fresh_log()
    to_top()
    tap("switch_calls")
    check("the app starts its helper again and lets calls in", wait_for(text="Everyone can reach you", timeout=90), screen_text())
    check("the access points are as before", points() == JIO_POINTS, points())
    check("the user had nothing to do with it", keeper() and not may_press())

    # Away from Wi-Fi.
    check("cut once more", cut(), screen_text())
    sh("svc wifi disable")
    stop_keeper()
    pause(5)
    to_top()
    tap("switch_calls")
    check("without Wi-Fi it says that calls are not back", wait_for(text="Calls are not back yet"), screen_text())
    check("what the app needs", reach(text="Connect to Wi-Fi, and it goes on by itself"), screen_text())
    check("and how to get them back by hand", reach(text="three dots at the top and then Reset to default"), screen_text())
    shot("62_back_by_hand")
    check("a reminder says so", wait_until(lambda: "Calls to Jio can't come in yet" in reminders(), 5), reminders())
    tap("open_points")
    pause(2)
    check("the page for access points opens", in_front(SIM_PAGE))
    reset_points()
    check("the phone has its connection for calls again", wait_until(calls_can_come, 40))
    after_reset = points()
    open_app()
    check("the app notices that by itself", wait_for(text="Everyone can reach you", timeout=30), screen_text())
    check("the reminder is gone", wait_until(lambda: "Jio" not in reminders(), 10), reminders())

    # Wi-Fi comes back while the app waits for it.
    to_top()
    tap("switch_calls")
    check("without Wi-Fi it can't cut them either", reach("open_wifi"), screen_text())
    shot("63_waits_for_wifi")
    sh("svc wifi enable")
    check("as soon as there is Wi-Fi, the app goes on by itself", is_cut(90), screen_text())

    # The phone has forgotten the app, as after "Revoke USB debugging authorisations".
    root(f"am force-stop {PKG}; rm /data/data/{PKG}/files/debugging.key")
    stop_keeper()
    open_app()
    to_top()
    tap("switch_calls")
    check("it says that it has to set itself up again", reach("try_again", timeout=60) and "set itself up" in screen_text(), screen_text())
    shot("64_forgotten")
    tap("try_again")
    allow()
    check("then the app sets itself up again", until_back(120) and keeper(), sh("ps -A | grep -i sanjoy"))
    check("and calls come in", wait_for(text="Everyone can reach you", timeout=60) and points() == after_reset,
          (screen_text(), points(), after_reset))


@section("Not reachable, through a restart of the phone")
def cut_restart():
    check("cut", cut(), screen_text())
    restart_phone()
    check("the calls stay cut", points()[1][1] == "ims.sleep-off", points())
    check("a reminder says so without opening the app", wait_until(lambda: "Calls to Jio are cut" in reminders(), 60), reminders())
    check("the app's helper starts again without opening the app", wait_until(keeper, 180),
          sh(f"dumpsys jobscheduler | grep -A25 {PKG}/.HelperJob")[:1500])
    open_app()
    check("the app knows", is_cut(), screen_text())
    to_top()
    tap("switch_calls")
    check("calls come back", wait_for(text="Everyone can reach you", timeout=60), screen_text())
    check("and the access points are as before", points() == JIO_POINTS, points())


def restart_phone():
    fresh_log()
    adb("reboot")
    time.sleep(10)
    adb("wait-for-device", timeout=400)
    wait_until(lambda: sh("getprop sys.boot_completed") == "1", 400)
    sh("wm dismiss-keyguard; input keyevent 82; logcat -G 16M")
    demand_keys()
    root("setprop ctl.restart adbd")
    time.sleep(4)
    adb("wait-for-device")
    pause(20)


@section("An update while calls are cut")
def update_helper():
    newer = os.environ.get("NEXT_APK")
    if not newer:
        return
    check("cut", cut(), screen_text())
    sh("input keyevent HOME")
    before = keeper()
    check("a newer version installs", "Success" in install(newer), before)
    check("its helper takes the place of the old one", wait_until(lambda: keeper() not in ("", before), 60), (before, keeper()))
    open_app()
    check("the calls are still cut", is_cut(), screen_text())
    to_top()
    tap("switch_calls")
    check("and come back", wait_for(text="Everyone can reach you", timeout=60) and points() == JIO_POINTS, points())


@section("Uninstalled while calls are cut")
def uninstalled():
    check("the SIM is Jio's again", with_jio())
    check("cut", cut(), screen_text())
    adb("uninstall", PKG)
    check("the app is gone, and the calls are still cut", not uid(PKG) and points()[1][1] == "ims.sleep-off", points())
    check("its helper brings them back and leaves", wait_until(lambda: points() == JIO_POINTS and not keeper(), 180),
          (points(), keeper()))
    without_jio()


def scroll_to(text, swipes=25):
    """For the long lists of the phone's settings."""
    w, h = screen()
    for _ in range(swipes):
        n = find(text=text)
        if n:
            return n
        sh(f"input swipe {w // 2} {int(h * 0.75)} {w // 2} {int(h * 0.45)} 300")
        pause(0.7)
    raise AssertionError(f"not in the list: {text}")


def press(n):
    x, y = centre(n)
    sh(f"input tap {x} {y}")
    pause(2)


@section("The app does not find its way, and the user shows it")
def helped():
    """The phone's settings are in another language than the phone, so nothing on them is called what the app expects."""
    if uid(PKG):
        adb("uninstall", PKG)
    check("the app installs", "Success" in install(sys.argv[1]))
    pause(10)  # Android is still busy forgetting the choices for the one that is gone.
    allow_everything()
    with_jio()
    with_jio_points()
    old = keeper()  # Of the app that was there before. It leaves within a minute.
    sh("svc wifi enable; settings put global development_settings_enabled 1; settings put global adb_wifi_enabled 0; "
       "cmd locale set-app-locales com.android.settings --user 0 --locales de-DE")
    fresh_log()
    open_app()
    to_top()
    tap("mode_not_reachable")
    tap("way_calls")
    to_top()
    tap("switch_calls")
    tap("explain_continue", scroll=False)
    allow()
    wait_until(lambda: in_front("com.android.settings"), 30)
    pause(30)
    shot("81_asks_for_help")
    check("the app waits for the user", may_press() and says_so_on_top() and keeper() in ("", old), (old, keeper()))
    # Reading the screen here takes the permission to press away from the app for a moment, which no user does. It has
    # to live with that.
    line = find(text="(?i)^(debugging über wlan|wlan-debugging|drahtloses debugging)$")
    check("what the user needs is in view", line, screen_text())
    press(line)
    shot("82_wireless")
    press(next(n for n in nodes() if n.get("checkable") == "true"))
    pause(6)  # Should the phone ask about the network, the app knows that question in any language.
    shot("83_wireless_on")
    press(find(text="(?i)kopplungscode"))
    pause(6)
    shot("84_goes_on")
    check("as soon as the code is there, the app goes on by itself", wait_until(lambda: keeper() not in ("", old), 90),
          (old, keeper()))
    check("it comes back", until_back(60))
    check("the helper of the app from before has left", wait_until(lambda: old not in keeper().split(), 90), (old, keeper()))
    check("and the calls to Jio are cut", is_cut() and points()[1][1] == "ims.sleep-off", (screen_text(), points()))
    to_top()
    tap("switch_calls")
    check("everything is as before", wait_for(text="Everyone can reach you", timeout=60) and points() == JIO_POINTS, points())
    sh("cmd locale set-app-locales com.android.settings --user 0 --locales ''")
    without_jio()


def service_for_calls():
    return sh("cmd phone ims get-ims-service -s 0 -c")


@section("The stronger way")
def stronger():
    before = service_for_calls()
    fresh_log()
    check("cut in the gentle way", cut(), screen_text())
    tap("cut_fails")  # It was checked before, and rings after all.
    check("it offers the stronger way", reach("try_stronger"), screen_text())
    shot("64_fails")
    tap("copy_report")
    pause(12)  # Android shows what was copied, right on top of the next button.
    tap("try_stronger")
    check("and says first what that means", wait_for(text="Emergency calls won't work meanwhile"), screen_text())
    shot("65_stronger")
    tap("explain_continue", scroll=False)
    check("the phone gives up its service for calls", wait_until(lambda: service_for_calls() == "none", 40), service_for_calls())
    check("the access points are as before", wait_until(lambda: points() == JIO_POINTS, 40), points())
    check("it asks to be checked again", reach("cut_works"), screen_text())
    tap("cut_fails")
    check("if that does not work either, it says so", reach(text="doesn't work on this phone"), screen_text())
    shot("66_fails_too")
    to_top()
    tap("switch_calls")
    check("the phone gets its service back", wait_until(lambda: service_for_calls() == before, 40), service_for_calls())
    check("everyone can reach you", wait_for(text="Everyone can reach you", timeout=30), screen_text())

    tap("switch_calls")
    check("cut in the stronger way at once", wait_until(lambda: service_for_calls() == "none", 40), service_for_calls())
    restart_phone()
    check("after a restart the phone has its service again", service_for_calls() == before, service_for_calls())
    check("a reminder says that calls come in again", wait_until(lambda: "The phone has restarted" in reminders(), 60), reminders())
    open_app()
    check("and the switch is off", not is_on("switch_calls"), screen_text())
    check("the next time the gentle way is used again", cut() and points()[1][1] == "ims.sleep-off", points())
    check("and it says that this was not enough", reach(text="and it restarted after the stronger one"), screen_text())
    to_top()
    tap("switch_calls")
    check("everything is as before", wait_for(text="Everyone can reach you", timeout=60) and points() == JIO_POINTS, points())
    tap("way_sim")
    tap("mode_busy")
    stop_asking_for_calls()
    sh("svc data enable; svc wifi enable")
    reset_points()
    without_jio()


@section("After an update, and without being the caller ID app")
def update():
    if uid(PKG):
        adb("uninstall", PKG)
    check("the version before installs", "Success" in install(os.environ.get("OLD_APK") or sys.argv[1]))
    for permission in ("READ_PHONE_STATE", "POST_NOTIFICATIONS"):
        sh(f"pm grant {PKG} android.permission.{permission}")
    with_jio()
    fresh_log()
    open_app()
    pause(5)  # Android needs a moment to notice that the new app has such a service.
    allow_accessibility()
    runs = lambda: "label=Sanjoy" in sh("dumpsys accessibility | grep -A6 'Bound services'")
    check("Android runs its accessibility service", wait_until(runs, 30), sh("dumpsys accessibility | grep -A6 'Bound services'"))
    is_12 = "versionName=1.2" in sh(f"dumpsys package {PKG} | grep versionName")
    if is_12:
        # It only looks at its permissions when it comes to the front.
        sh("input keyevent HOME")
        pause(1)
        open_app()
        to_top()
        tap("mode_not_reachable")
        tap("switch_calls")
        check("version 1.2 sets its access point", at_work_until_done("39_with_12") and "APN select Quiet" in pressed(), pressed())
    sh("input keyevent HOME")
    check("this version installs over it", "Success" in install(sys.argv[1]))
    check("Android runs its service again", wait_until(runs, 40), sh("dumpsys accessibility | grep -A6 'Bound services'"))
    check("as long as that is so, payments do not work", not payments_work())
    check("without being opened, the app gives the permission back", wait_until(lambda: not may_press(), 150))
    check("then payments work", payments_work())

    choose_shortcut()
    fresh_log()
    open_app()
    to_top()
    if is_12:
        check("it says what is left to do", wait_for(text="Jio's old access point is not back yet"), screen_text())
        tap("try_again")
        allow()
    else:
        tap("mode_not_reachable")
        switch_calls()
    check("\"Not reachable\" works", at_work_until_done("40_updated"), pressed())
    check("every press was needed and right",
          pressed() == ["APN select Jio 4G", "APN delete Quiet"] * is_12 + ["SIM 1 off"], pressed())
    check("it says that Jio is off", wait_for(text="The Jio SIM is off"), screen_text())
    fresh_log()
    open_app()
    switch_calls()
    check("everything is put back", at_work_until_done("42_back") and pressed() == ["SIM 1 on"], pressed())
    check("everyone can call again", wait_for(text="Everyone can reach you"), screen_text())
    without_jio()


@section("Coming from version 1.4, stuck where that wanted Shizuku")
def from_shizuku():
    old = os.environ.get("OLD_APK")
    if not old:
        return
    if uid(PKG):
        adb("uninstall", PKG)
    check("the version before installs", "Success" in install(old))
    if "versionName=1.4" not in sh(f"dumpsys package {PKG} | grep versionName"):
        return
    pause(10)
    for permission in ("READ_PHONE_STATE", "POST_NOTIFICATIONS"):
        sh(f"pm grant {PKG} android.permission.{permission}")
    check("Jio's access points are there", with_jio() and with_jio_points(), points())
    sh("svc wifi enable; settings put global development_settings_enabled 1")
    fresh_log()
    open_app()
    to_top()
    tap("mode_not_reachable")
    tap("way_calls")
    to_top()
    tap("switch_calls")
    check("version 1.4 wants Shizuku", wait_for("get_helper"), screen_text())
    sh("input keyevent HOME")
    check("this version installs over it", "Success" in install(sys.argv[1]))
    pause(5)
    choose_shortcut()

    open_app()
    to_top()
    shot("43_from_shizuku")
    check("nobody is told that calls are cut", "Everyone can reach you" in screen_text(), screen_text())
    tap("switch_calls")
    if wait_for("explain_continue", timeout=5):
        tap("explain_continue", scroll=False)
    allow()
    check("the app sets itself up", until_back(150) and keeper(), sh("ps -A | grep -i sanjoy"))
    check("and the calls to Jio are cut", is_cut(90) and points()[1][1] == "ims.sleep-off", (screen_text(), points()))
    shot("44_without_shizuku")
    to_top()
    tap("switch_calls")
    check("they come back", wait_for(text="Everyone can reach you", timeout=60) and points() == JIO_POINTS, points())
    without_jio()


@section("Coming from version 1.0 with a divert")
def old_divert():
    without_jio()  # Jio has another code for that.
    sh(f"am force-stop {PKG}")
    old = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <set name="diverts"><string>0</string></set><set name="confirmed" /><set name="removing" />
    <set name="lineNames"><string>0:T-Mobile</string></set>
    <string name="planTarget">5550100200</string><int name="planOffSlot" value="-1" />
    <string name="callMode">SWITCHED_OFF</string><boolean name="callsStopped" value="true" />
    <boolean name="engaged" value="true" /><boolean name="keepDiverts" value="false" />
    <boolean name="askedNotifications" value="true" /><boolean name="appsCut" value="false" />
</map>"""
    with open(f"{OUT}/old.xml", "w") as f:
        f.write(old)
    adb("push", f"{OUT}/old.xml", "/data/local/tmp/old.xml")
    file = f"/data/data/{PKG}/shared_prefs/sleep.xml"
    root(f"cat /data/local/tmp/old.xml > {file}")  # Keeps the owner and the label of the file.
    open_app()
    check("nothing is switched on any more", not is_on("switch_calls"), screen_text())
    check("the app says that calls are still passed on", wait_for("end_divert"), screen_text())
    shot("24_old_divert")
    tap("end_divert")
    check("the Phone app opens with the code that ends it", wait_for(text=re.escape("##21#")), screen_text()[:300])
    shot("24_phone_app")
    open_app()
    tap("divert_ended")
    check("after that it is not mentioned again", wait_for("end_divert", gone=True))


@section("Turning the phone, dark mode, large text")
def shapes():
    open_app()
    sh("cmd uimode night yes")
    pause(2)
    shot("23_dark")
    sh("settings put system font_scale 1.5")
    pause(2)
    shot("24_dark_large_text")
    check("still open after both changes", wait_for("switch_apps") or wait_for("switch_calls"))
    sh("settings put system font_scale 1.0; cmd uimode night no")
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
    pause(3)
    shot("25_sideways")
    check("still open when turned", PKG in sh("dumpsys activity activities | grep -m1 topResumedActivity"))
    sh("settings put system user_rotation 0")
    pause(2)


@section("Another VPN app takes over")
def takeover():
    if len(sys.argv) < 3:
        return
    other = f"{PKG}.debug"  # The debug build is a VPN app too, and Android sees it as a different app.
    check("the other VPN app installs", "Success" in install(sys.argv[2]))
    sh(f"appops set {PKG} ACTIVATE_VPN allow; appops set {other} ACTIVATE_VPN allow")
    open_app()
    to_top()
    tap("switch_apps")
    check("apps are cut off first", wait_for(text="Apps are cut off"))
    sh(f"am start -W -n {other}/{PKG}.MainActivity")
    pause(1.5)
    tap("switch_apps")
    pause(3)
    note = sh("dumpsys notification --noredact | grep 'android.title'")
    check("the app says that apps have internet again", "Apps have internet again" in note, note[:400])
    sh(f"am force-stop {other}")
    adb("uninstall", other)
    open_app()
    to_top()
    check("its switch is off", not is_on("switch_apps"), screen_text())


@section("Pictures of every state")
def pictures():
    if len(sys.argv) < 3:
        return
    check("the debug build installs", "Success" in install(sys.argv[2]))
    scenes = ("home both_busy contacts_ring role_lost second_profile off_ready off_working off_done "
              "off_stuck off_busy_meanwhile back_working back_stuck back_waiting back_done sims_unknown "
              "jio_ready jio_working jio_done jio_others_ring jio_no_internet jio_only jio_stuck jio_cleaning "
              "jio_not_cleaned jio_back jio_back_cleaning "
              "cut_ready cut_working cut_check cut_check_airtel cut_done cut_fails cut_fails_too cut_new cut_lost "
              "cut_blocked cut_no_wifi cut_new_network cut_stuck cut_back cut_back_no_wifi "
              "old_divert allow_phone allow allow_shortcut allow_back allow_restricted allow_helper allow_helper_first "
              "allow_helper_wifi allow_helper_shortcut").split()
    for scene in scenes:
        sh(f"am start -W -S -n {PKG}.debug/{PKG}.PreviewActivity --es scene {scene}")
        pause(1.6)
        shot(f"scene_{scene}")
        if scene.startswith(("cut_", "allow_helper")):
            w, h = screen()
            for _ in range(2):
                sh(f"input swipe {w // 2} {int(h * 0.8)} {w // 2} {int(h * 0.2)} 200")
            pause(1)
            shot(f"scene_{scene}_below")


def sent(user):
    """How many bytes this app has sent over Wi-Fi and mobile internet, by Android's own count."""
    counts = root("dumpsys netstats detail", timeout=90)
    parts = re.findall(rf" uid={user} set=\w+ tag=0x0\n(.*?)(?=\n *ident=|\n\S|\Z)", counts, re.S)
    return sum(int(n) for part in parts for n in re.findall(r" tb=(\d+)", part))


@section("The app talks to nobody")
def talks_to_nobody():
    # What it says to its helper and to the phone's debugging stays inside the phone, which Android does not count.
    check("Chrome is in the internet", reaches(uid("com.android.chrome")))
    check("the app's helper runs", cut() and keeper(), screen_text())
    to_top()
    tap("switch_calls")
    root("dumpsys netstats --poll")
    chrome, own = sent(uid("com.android.chrome")), sent(uid(PKG))
    check("Android counts what apps send", chrome > 0, chrome)
    check("the app has never sent anything over the network", own == 0, own)


@section("No crashes")
def crashes():
    fresh_log()
    with open(f"{OUT}/logcat.txt") as f:
        log = f.read()
    crashed = [l for l in log.splitlines() if "FATAL EXCEPTION" in l]
    ours = re.findall(rf"FATAL EXCEPTION.*\n.*Process: {re.escape(PKG)}.*\n.*", log)
    check("the app never crashed", not ours, ours[:3])
    for line in [l for l in log.splitlines() if "ANR in " in l or "Reason: Input" in l][:10]:
        print("  ", line[:220])
    frozen = re.findall(rf"ANR in {re.escape(PKG)}[^\n]*", log)
    check("the app never froze", not frozen, frozen[:3])
    print("other apps' crashes in the log:", len(crashed) - len(ours))


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT)
    serve()
    first = [first_look, cut_off, surf, new_app, choose, restart, give_back, revoke, busy, both, calls_back,
             set_up, android_page, samsung_page, not_reachable, by_hand, clean_up, permission]
    second = [self_setup, keep_internet, helper_gone, cut_restart, update_helper, stronger, talks_to_nobody, shapes,
              takeover, old_divert, uninstalled, helped, update, from_shizuku, pictures]
    steps = {"first": first, "second": second}.get(os.environ.get("PART"), first + second)
    only = os.environ.get("ONLY")
    for step in [prepare, *steps, crashes]:
        if step == second[0]:
            demand_keys()
            be("unroot")
        if not only or step.__name__ in only.split(",") or step in (prepare, crashes):
            step()
    failed = [r for r in results if not r[1]]
    print(f"\n{len(results) - len(failed)} of {len(results)} checks passed")
    for name, _, detail in failed:
        print(f"  FAIL  {name}   [{detail[:300]}]")
    with open(f"{OUT}/summary.txt", "w") as f:
        f.writelines(f"{'PASS' if ok else 'FAIL'}\t{name}\t{detail if not ok else ''}\n" for name, ok, detail in results)
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
