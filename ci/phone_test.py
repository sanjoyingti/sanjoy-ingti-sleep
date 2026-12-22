#!/usr/bin/env python3
"""Uses the app on an emulator the way a person would, and checks that it does what it says.

    python3 ci/phone_test.py path/to/app.apk [path/to/debug.apk]

Apps are cut off for real (network traffic is sent as each app's own user id) and phone calls really
come in (through the emulator's modem). Screenshots and logs end up in the folder $OUT.
"""

import http.server
import os
import re
import shutil
import socketserver
import subprocess
import sys
import threading
import time
import traceback
import xml.etree.ElementTree as ET

PKG = "com.sanjoyingti.sleep"
OUT = os.environ.get("OUT", "phone-test")
SDK = os.environ.get("ANDROID_HOME", "")
SLOW = float(os.environ.get("SLOW", "1"))
WEB_PORT, TICK_PORT = 8123, 8124
WHATSAPP, MESSENGER = "com.whatsapp", "com.facebook.orca"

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


def make_stand_in(pkg, label):
    """An empty app with the package name of a real one, so no real one has to be downloaded."""
    folder = f"{OUT}/tmp_{pkg}"
    os.makedirs(folder, exist_ok=True)
    tools = f"{SDK}/build-tools/" + sorted(os.listdir(f"{SDK}/build-tools"))[-1]
    platforms = [p for p in os.listdir(f"{SDK}/platforms") if os.path.exists(f"{SDK}/platforms/{p}/android.jar")]
    jar = f"{SDK}/platforms/{sorted(platforms)[-1]}/android.jar"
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
    key = f"{OUT}/stand_in.jks"
    if not os.path.exists(key):
        subprocess.run(["keytool", "-genkeypair", "-keystore", key, "-storepass", "standin", "-keypass", "standin",
                        "-alias", "a", "-keyalg", "RSA", "-dname", "CN=stand-in"], check=True, capture_output=True)
    subprocess.run([f"{tools}/aapt2", "link", "-I", jar, "--manifest", f"{folder}/AndroidManifest.xml",
                    "-o", f"{folder}/raw.apk"], check=True)
    subprocess.run([f"{tools}/zipalign", "-f", "4", f"{folder}/raw.apk", f"{folder}/app.apk"], check=True)
    subprocess.run([f"{tools}/apksigner", "sign", "--ks", key, "--ks-pass", "pass:standin", f"{folder}/app.apk"],
                   check=True, capture_output=True)
    return f"{folder}/app.apk"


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
    check("the app installs", "Success" in install(sys.argv[1]))
    check("a stand-in for WhatsApp installs", "Success" in install(make_stand_in(WHATSAPP, "WhatsApp")))
    wants = sh(f"dumpsys package {PKG} | grep 'android.permission.INTERNET'")
    check("the app has no internet permission of its own", not wants, wants)
    awake(WHATSAPP, "com.android.chrome", "com.google.android.gms")
    sh("cmd uimode night no")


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
    check("a stand-in for Messenger installs", "Success" in install(make_stand_in(MESSENGER, "Messenger")))
    awake(MESSENGER)
    messenger = uid(MESSENGER)
    check("it is cut off within a few seconds", wait_until(lambda: not reaches(messenger), 25))
    check("Chrome was not disturbed", reaches(uid("com.android.chrome")))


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


def press_call(code):
    """Android opens the Phone app with the code typed in. Presses call and closes the answer."""
    typed = wait_for(text=re.escape(code), timeout=15)
    shot(f"18_phone_app_{'on' if code.startswith('**') else 'off'}")
    check(f"the Phone app opens with {code} typed in", typed, screen_text()[:300])
    if typed is None:
        return
    # Suggested contacts have a call button of their own; the green one is the lowest on the screen.
    buttons = [n for n in nodes() if re.search("^(Call|dial)$", n.get("text") or n.get("content-desc") or "")]
    x, y = centre(max(buttons, key=lambda n: centre(n)[1]))
    sh(f"input tap {x} {y}")
    pause(6)
    shot(f"18_answer_{'on' if code.startswith('**') else 'off'}")
    print("  the phone answers:", screen_text()[:300], flush=True)
    for _ in range(3):
        if not find(text="^OK$"):
            break
        tap(text="^OK$", scroll=False)
        pause(2)


@section("Switched off")
def switched_off():
    open_app()
    to_top()
    tap("mode_switched_off")
    shot("14_switched_off_not_set_up")
    tap("switch_calls")
    check("the setup page opens", wait_for("allow_phone"))
    tap("allow_phone", scroll=False)
    wait_for(text="(?i)make and manage phone calls")
    shot("15_android_asks_phone")
    tap("permission_allow_button", scroll=False)
    check("it asks for the number", wait_for("number"))
    tap("number", scroll=False)
    sh("input text 5550100200")
    pause(1)
    shot("16_setup_number")
    if find("save_plan") is None:
        sh("input keyevent BACK")
    tap("save_plan")
    check("the switch is on and the step is listed", wait_for(text="Pass .* calls to"), screen_text())
    shot("17_step")

    tap("divert_0")
    press_call("**21*5550100200#")
    open_app()
    pause(2)
    reported = "mCallForwarding=true" in sh("dumpsys telephony.registry")
    print("  the phone reports the divert:", reported, flush=True)
    shot("19_after_code")
    if reported:
        check("the step is ticked by itself", wait_for(text="calls go to", timeout=10), screen_text())
    else:
        check("the step waits for the user's word", wait_for("worked_0"), screen_text())
        tap("worked_0")
    check("the step is ticked", wait_for(text="calls go to"), screen_text())
    check("the screen says calls are stopped", wait_for(text="Phone calls are stopped"), screen_text())
    to_top()
    shot("20_switched_off_done")

    tap("switch_calls")
    check("calls are not claimed to be back too early", wait_for(text="Calls are not back yet"), screen_text())
    shot("21_coming_back")
    tap("undivert_0")
    press_call("##21#")
    open_app()
    pause(2)
    if find("worked_0"):
        tap("worked_0")
    check("afterwards everyone can reach you", wait_for(text="Everyone can reach you", timeout=25), screen_text())


@section("The SIM page")
def sim_page():
    out = sh("am start -W -a android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS")
    check("Android has the SIM page the app opens", "Error" not in out, out)
    pause(2)
    shot("22_sim_page")
    sh("input keyevent BACK")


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
    scenes = ("home both_busy contacts_ring role_lost second_profile off_no_plan off_ready off_steps off_sent "
              "off_busy_meanwhile off_done wrong_sim off_kept coming_back coming_back_divert coming_back_word "
              "coming_back_kept setup_two setup_known setup_one setup_no_access").split()
    for scene in scenes:
        sh(f"am start -W -S -n {PKG}.debug/{PKG}.PreviewActivity --es scene {scene}")
        pause(1.6)
        shot(f"scene_{scene}")


@section("No crashes")
def crashes():
    log = adb("logcat", "-b", "crash,main,system", "-d", timeout=120)
    with open(f"{OUT}/logcat.txt", "w") as f:
        f.write(log)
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
    steps = [prepare, first_look, cut_off, surf, new_app, choose, restart, give_back, revoke, busy, both, calls_back,
             switched_off, sim_page, shapes, takeover, pictures, crashes]
    only = os.environ.get("ONLY")
    for step in steps:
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
