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

**Switched off** is said by the network, not by the phone, so a normal app cannot switch it on alone.
With two SIMs, one SIM passes its calls to the other, and you turn that other SIM off on Android's SIM
page. For the first part the app opens the Phone app with the network's code typed in; Android leaves
pressing *call* to you, as a protection against call forwarding scams. The divert can stay on, and then
only the SIM has to be switched next time. Never turn both SIMs off: on some Galaxy phones the SIM page
stopped opening afterwards.

## Limits

- Android allows one VPN at a time, so another VPN app and *Cut off apps* cannot be on together.
- A second copy of an app in Dual Messenger, Secure Folder or a work profile is not cut off.
- Before uninstalling the app, switch *Stop phone calls* off. A call divert is kept by the network,
  not by the phone, and would stay on. Dial `##21#` on Airtel or `*402` on Jio to remove it by hand.

## Building

JDK 21, the Android SDK (platform 36) and Gradle 8.14.3:

    gradle :app:assembleRelease

Without `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` in the environment the
APK is signed with a throwaway key. It works, but does not install over the released app.

`ci/phone_test.py` uses the app on an emulator the way a person would: it cuts apps off and checks
their network traffic, calls the phone and restarts it. GitHub runs it for every change, on Android 16
and Android 17.

| Folder | What is in it |
| --- | --- |
| `app/src/main/java/.../apps` | Which apps are cut off, and the VPN that does it |
| `app/src/main/java/.../calls` | Declining calls, the SIMs and the divert codes |
| `app/src/main/java/.../ui` | The screens |
| `app/src/debug` | A test screen for screenshots, not part of the released app |
| `ci` | The emulator test |
