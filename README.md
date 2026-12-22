# Sanjoy ingti sleep

An Android app for being left alone while you surf on Wi-Fi. It has two switches:

- **Cut off apps.** WhatsApp, Messenger and every other app go offline. Only the browsers and the
  apps you choose keep internet.
- **Stop phone calls.** Callers hear that you are **busy** or that your phone is **switched off**.
  Wi-Fi keeps working and flight mode is not used.

Needs Android 12 or newer. No root and no computer.

**Download:** [the app](https://github.com/sanjoyingti/sanjoy-ingti-sleep/raw/downloads/Sanjoy-ingti-sleep.apk)
and [its source code](https://github.com/sanjoyingti/sanjoy-ingti-sleep/raw/downloads/Sanjoy-ingti-sleep-source.zip),
kept in the `downloads` branch.

## How it works

**Cut off apps** uses Android's VPN switch, the only way a normal app can stop others from using the
internet. The VPN leads nowhere: what the cut-off apps send is dropped on the phone. The apps that
keep internet are not routed into it, so they run at full speed. The app itself has no internet
permission.

The push services (Google Play services, Samsung Push) are cut off too, because WhatsApp and
Messenger are woken up through them when someone calls. Text messages and normal phone calls are not
affected by this switch.

**Busy** declines every call before the phone rings, using Android's call screening. It needs to be
the caller ID and spam app, and may see your contacts, because Android otherwise lets calls from
saved contacts through.

**Switched off** is said by the network itself once a SIM is off. The app switches the SIMs off for
you: it opens the phone's SIM page, presses the switch of each SIM, says yes to the question and comes
back. It switches them on again the same way. Android gives apps no other way to do this, so the app
needs the accessibility permission. It reads the screen only while it is switching SIMs, and presses
nothing but the switches of the SIMs and the yes that follows. Wi-Fi is not touched.

The app checks with Android that each SIM really went off. If one did not, it says so and does not claim
that calls are stopped. The mobile data SIM goes off last and comes back first, so it stays the mobile
data SIM.

## Limits

- Android allows one VPN at a time, so another VPN app and *Cut off apps* cannot be on together.
- A second copy of an app in Dual Messenger, Secure Folder or a work profile is not cut off.
- While the SIMs are off you cannot make calls, and no SMS arrives, so no one-time passwords either.
- The phone has to be unlocked while the app switches the SIMs, because it uses the real page. The app
  keeps the screen on for that long.
- Before uninstalling the app, switch *Stop phone calls* off, or switch the SIMs on by hand in the
  phone's settings.
- Version 1.0 could pass calls on to another number. The app reminds you if that may still be so. To end
  it by hand, dial `##21#` on Airtel or `*402` on Jio.

## Building

JDK 21, the Android SDK (platform 36) and Gradle 8.14.3:

    gradle :app:assembleRelease

Without `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` in the environment the
APK is signed with a throwaway key. It works, but does not install over the released app.

`ci/phone_test.py` uses the app on an emulator the way a person would: it cuts apps off and checks
their network traffic, calls the phone, restarts it, and has the app switch the virtual SIM off and on.
It does that on Android's SIM page and on a copy of Samsung's. GitHub runs it for every change, on
Android 16 and Android 17.

| Folder | What is in it |
| --- | --- |
| `app/src/main/java/.../apps` | Which apps are cut off, and the VPN that does it |
| `app/src/main/java/.../calls` | Declining calls, and switching the SIMs off and on |
| `app/src/main/java/.../ui` | The screens |
| `app/src/debug` | A test screen for screenshots, not part of the released app |
| `ci` | The emulator test, and the copy of Samsung's SIM page |
