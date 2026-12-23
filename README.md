# Sanjoy ingti sleep

An Android app for being left alone while you surf. It has two switches:

- **Cut off apps.** WhatsApp, Messenger and every other app go offline. Only the browsers and the
  apps you choose keep internet.
- **Stop phone calls.** Callers hear that you are **busy**, **not reachable** or **switched off**. Flight
  mode is not used.

| Callers hear | Internet that keeps working | How |
| --- | --- | --- |
| Busy | Wi-Fi and every SIM | Every call is declined before the phone rings |
| Not reachable (Jio) | Wi-Fi and the other SIM | Only the Jio SIM is switched off |
| Switched off | Wi-Fi | All SIMs are switched off |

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

**Not reachable** and **Switched off** are said by the network itself once a SIM is off. The app switches the
SIMs off for you: it opens the phone's SIM page, presses the switch of each SIM, says yes to the question and
comes back. It switches them on again the same way. The app checks with Android that each SIM really went off.
If one did not, it says so and does not claim that calls are stopped.

With *Not reachable* only the Jio SIM goes off. The other SIM takes over the mobile internet, and calls to it are
declined. Whether a caller hears "not reachable" or "switched off" is up to Jio.

The first SIM that comes on while all are off gets the job of the mobile data SIM. So before Jio comes back, the
other SIM goes off for a moment, and Jio has its job again afterwards.

Jio's own internet cannot stay on for this. Jio carries calls over its data network, and a Galaxy keeps that
connection up. Version 1.2 tried to take it away with an access point named `Quiet`, which worked on plain
Android but not on a Galaxy S25 Ultra. Where it still is, this version removes it.

For *Not reachable* and *Switched off* the app needs the accessibility permission, because Android gives
apps no other way to change these settings. It reads the screen only while it is at work on the phone's SIM
page (and on the one for access points, to clean up after version 1.2), and presses nothing else. The pages
have to be in English. If you would rather not allow it, press the switch on the SIM page yourself. The app
opens the page and keeps track.

**Payment apps.** Google Pay and others do not let anyone pay while an app from outside the Play Store has
that permission. So this app does not keep it. It switches the permission off itself as soon as the work is
done or stuck, or after two minutes when there is nothing to do, and asks for it again the next time. The
quick way to allow it is Android's own shortcut: choose the app once under Accessibility > Accessibility shortcuts >
Volume up and down buttons, and from then on hold both buttons for 3 seconds when it asks.

## Limits

- Android allows one VPN at a time, so another VPN app and *Cut off apps* cannot be on together.
- A second copy of an app in Dual Messenger, Secure Folder or a work profile is not cut off.
- While a SIM is off you cannot make calls with it, and no SMS arrives, so no one-time passwords either. UPI
  apps are tied to the SIM and may ask for the number to be verified again.
- With *Not reachable*, calls to the other SIM are declined if the app is the caller ID app, so those callers
  hear that you are busy. Otherwise they ring.
- The phone has to be unlocked while the app works on the phone's settings pages. The app keeps the
  screen on for that long.
- Once Google Pay has shown "Payments blocked for safety", it wants the phone to be restarted after the
  permission is off.
- Before uninstalling the app, switch *Stop phone calls* off, or switch the SIMs on in the phone's SIM manager.
- Version 1.0 could pass calls on to another number. The app reminds you if that may still be so. To end
  it by hand, dial `##21#` on Airtel or `*402` on Jio.

## Building

JDK 21, the Android SDK (platform 36) and Gradle 8.14.3:

    gradle :app:assembleRelease

Without `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` in the environment the
APK is signed with a throwaway key. It works, but does not install over the released app.

`ci/phone_test.py` uses the app on an emulator the way a person would: it cuts apps off and checks
their network traffic, calls the phone, restarts it, and has the app switch SIMs off and on. It does that on
Android's own SIM page and on copies of Samsung's pages. After that it asks Android, the way a payment app
does, which apps may press things on the screen. GitHub runs it for every change, on Android 16 and
Android 17. The emulator has only one SIM. What happens with two is checked with a pretend phone in the unit
tests.

| Folder | What is in it |
| --- | --- |
| `app/src/main/java/.../apps` | Which apps are cut off, and the VPN that does it |
| `app/src/main/java/.../calls` | Declining calls, and working the phone's SIM page |
| `app/src/main/java/.../ui` | The screens |
| `app/src/debug` | A test screen for screenshots, not part of the released app |
| `ci` | The emulator test, and the copies of Samsung's pages |
