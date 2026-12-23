# Sanjoy ingti sleep

An Android app for being left alone while you surf. It has two switches:

- **Cut off apps.** WhatsApp, Messenger and every other app go offline. Only the browsers and the
  apps you choose keep internet.
- **Stop phone calls.** Callers hear that you are **busy**, **not reachable** or **switched off**. Flight
  mode is not used.

| Callers hear | Internet that keeps working | How |
| --- | --- | --- |
| Busy | Wi-Fi and every SIM | Every call is declined before the phone rings |
| Not reachable (Jio) | Wi-Fi and Jio | Jio's connection for calls is taken away |
| Switched off | Wi-Fi | The SIMs are switched off |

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
back. It switches them on again the same way. The app checks with Android that each SIM really went off.
If one did not, it says so and does not claim that calls are stopped. The mobile data SIM goes off last
and comes back first, so it stays the mobile data SIM.

**Not reachable** is for Jio, which carries calls over its data network and has no other way to a phone.
A phone has two connections to Jio, one for internet and one for calls, and its access points say which
is for what. The app adds an access point named `Quiet` that claims to be for both, and selects it:

| Field | Value |
| --- | --- |
| Name | `Quiet` |
| APN | `jionet` |
| MMSC | `http://quiet` |
| APN type | `default,supl,ims` |
| APN protocol | `IPv4/IPv6` |

Android then uses the internet connection for calls as well. Jio offers no calls there, so the phone
cannot sign in for them, while the internet goes on working. This only counts once the SIM connects
anew, so the app switches it off and on again. When you let calls in again, the app selects the old
access point, deletes `Quiet` and reconnects the SIM once more.

That Android behaves like this is checked with Android 16 and 17 for every change of this app
(`the_trick` in `ci/phone_test.py`). Samsung may have changed that part of Android, and what a caller hears is
up to Jio. Nobody has confirmed it with a real Galaxy and Jio yet, so call your number once from another
phone. Should a call still come in, the app declines it if it is the caller ID app, and tells you about it.

The MMSC is never used. It is there because Android takes two access points for the same one when they
only differ in name and type, and would mix `Quiet` into Jio's own.

For *Not reachable* and *Switched off* the app needs the accessibility permission, because Android gives
apps no other way to change these settings. It reads the screen only while it is at work on the phone's
pages for SIMs and access points, and presses nothing else. The pages have to be in English.

**Payment apps.** Google Pay and others do not let anyone pay while an app from outside the Play Store has
that permission. So this app does not keep it. It switches the permission off itself as soon as the work is
done, and after two minutes when it has nothing to do or got stuck, and asks for it again the next time.
The quick way to allow it is Android's own shortcut: choose the app once under Accessibility > Accessibility
shortcuts > Volume up and down buttons, and from then on hold both buttons for 3 seconds when it asks.

## Limits

- Android allows one VPN at a time, so another VPN app and *Cut off apps* cannot be on together.
- A second copy of an app in Dual Messenger, Secure Folder or a work profile is not cut off.
- While the SIMs are off you cannot make calls, and no SMS arrives, so no one-time passwords either. With
  *Not reachable* the same may go for the Jio SIM.
- With *Not reachable*, calls to another SIM are declined if the app is the caller ID app, so those
  callers hear that you are busy. Otherwise they ring.
- The phone has to be unlocked while the app works on the phone's settings pages. The app keeps the
  screen on for that long.
- Once Google Pay has shown "Payments blocked for safety", it wants the phone to be restarted after the
  permission is off.
- UPI apps are tied to the SIM. While it is switched off, they may ask for the number to be verified again.
- Before uninstalling the app, switch *Stop phone calls* off. By hand: switch the SIMs on in the SIM
  manager, and under Connections > Mobile networks > Access Point Names select your old access point and
  delete `Quiet`, or tap the three dots and Reset to default. Then restart the phone.
- Version 1.0 could pass calls on to another number. The app reminds you if that may still be so. To end
  it by hand, dial `##21#` on Airtel or `*402` on Jio.

## Building

JDK 21, the Android SDK (platform 36) and Gradle 8.14.3:

    gradle :app:assembleRelease

Without `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` in the environment the
APK is signed with a throwaway key. It works, but does not install over the released app.

`ci/phone_test.py` uses the app on an emulator the way a person would: it cuts apps off and checks
their network traffic, calls the phone, restarts it, and has the app switch the virtual SIM off and on
and change its access point. It does that on copies of Samsung's pages, those for access points both as
on Android 15 and as on Android 16. After that it asks Android, the way a payment app does, which apps may
press things on the screen. GitHub runs it for every change, on Android 16 and Android 17.

| Folder | What is in it |
| --- | --- |
| `app/src/main/java/.../apps` | Which apps are cut off, and the VPN that does it |
| `app/src/main/java/.../calls` | Declining calls, and working the phone's pages for SIMs and access points |
| `app/src/main/java/.../ui` | The screens |
| `app/src/debug` | A test screen for screenshots, not part of the released app |
| `ci` | The emulator test, and the copies of Samsung's pages |
