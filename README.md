# Sanjoy ingti sleep

An Android app for being left alone while you surf. It has two switches:

- **Cut off apps.** WhatsApp, Messenger and every other app go offline. Only the browsers and the
  apps you choose keep internet.
- **Stop phone calls.** Callers hear that you are **busy**, **not reachable** or **switched off**. Flight
  mode is not used.

| Callers hear | Internet that keeps working | How |
| --- | --- | --- |
| Busy | Wi-Fi and every SIM | Every call is declined before the phone rings |
| Not reachable (Jio) | Wi-Fi and every SIM, Jio too | Only the calls to Jio are cut. New |
| Not reachable (Jio) | Wi-Fi and the other SIM | Only the Jio SIM is switched off |
| Switched off | Wi-Fi | All SIMs are switched off |

Needs Android 12 or newer. No root and no computer.

**Download:** [the app](https://github.com/sanjoyingti/sanjoy-ingti-sleep/raw/downloads/Sanjoy-ingti-sleep.apk)
and [its source code](https://github.com/sanjoyingti/sanjoy-ingti-sleep/raw/downloads/Sanjoy-ingti-sleep-source.zip),
kept in the `downloads` branch.

## How it works

**Cut off apps** uses Android's VPN switch, the only way a normal app can stop others from using the
internet. The VPN leads nowhere: what the cut-off apps send is dropped on the phone. The apps that
keep internet are not routed into it, so they run at full speed.

The push services (Google Play services, Samsung Push) are cut off too, because WhatsApp and
Messenger are woken up through them when someone calls. Text messages and normal phone calls are not
affected by this switch.

**Busy** declines every call before the phone rings, using Android's call screening. It needs to be
the caller ID and spam app, and may see your contacts, because Android otherwise lets calls from
saved contacts through.

**Not reachable** and **Switched off** are said by the network itself once it cannot get through to the phone.
There are two ways to get there: switching the SIM off, or cutting only the calls to Jio.

### Switching the SIM off

The app switches the SIMs off for you: it opens the phone's SIM page, presses the switch of each SIM,
says yes to the question and comes back. It switches them on again the same way. The app checks with
Android that each SIM really went off. If one did not, it says so and does not claim that calls are
stopped.

With *Not reachable* only the Jio SIM goes off. The other SIM takes over the mobile internet, and calls
to it are declined. Whether a caller hears "not reachable" or "switched off" is up to Jio.

The first SIM that comes on while all are off gets the job of the mobile data SIM. So before Jio comes
back, the other SIM goes off for a moment, and Jio has its job again afterwards.

For this the app needs the accessibility permission, because Android gives apps no other way to press
these switches. It reads the screen only while it is at work on the phone's settings pages: the one for SIMs,
the one for access points, to clean up after version 1.2, and the developer options, to set itself up as
described below. It presses nothing else. The SIM page has to be in English. If you would rather not allow it,
press the switch on the SIM page yourself. The app opens the page and keeps track.

**Payment apps.** Google Pay and others do not let anyone pay while an app from outside the Play Store
has that permission. So this app does not keep it. It switches the permission off itself as soon as the
work is done or stuck, or after two minutes when there is nothing to do, and asks for it again the next
time. The quick way to allow it is Android's own shortcut: choose the app once under Accessibility >
Accessibility shortcuts > Volume up and down buttons, and from then on hold both buttons for 3 seconds
when it asks.

### Cutting only the calls to Jio

This keeps Jio's own internet on. It has been tested on virtual phones with Android 16 and 17, but not yet on a
Galaxy with a Jio SIM.

Phones make calls over 4G and 5G through a connection of their own, next to the one for internet. Jio has
nothing older, so without that connection no call gets in. The phone's list of access points says where it goes.
The app gives that one entry a name that no network knows (`ims` becomes `ims.sleep-off`), and Android ends the
connection. The entry for internet stays as it is. When calls are let in again, the entry gets back everything it
had before.

Changing that list takes more rights than Android gives an app. A computer on the debugging cable has them, and so
has whoever uses the phone's wireless debugging. Version 1.4 needed the app Shizuku for that. Now the app sets itself
up. When you use this for the first time, it

1. switches the developer options on (Build number, seven times; the phone may ask for your PIN),
2. switches wireless debugging on and allows it for the Wi-Fi you are on,
3. has the phone show a pairing code, reads it from the screen and answers it, the way a computer does,
4. starts its helper: a small program that comes with the app, runs with the rights of the phone's debugging, and
   waits for the app to ask it to change the list,
5. switches wireless debugging off again and gives the accessibility permission back.

You only hold both volume buttons to let it begin, and enter your PIN if the phone wants it. The helper goes on
without Wi-Fi until the phone restarts. After that the app starts it again by itself as soon as there is Wi-Fi, with
nothing to press.

What stays changed on the phone:

- Developer options and USB debugging are on. Without USB debugging the helper would end together with Wi-Fi. A
  computer still has to be allowed on the phone.
- The app has the permission `WRITE_SECURE_SETTINGS`, which it uses to switch wireless debugging on for the few seconds
  it takes to start the helper, together with the two switches above.
- The phone remembers your Wi-Fi and this app for wireless debugging. Normally it would forget the app after a week.
- On Galaxy phones, USB only charges until you choose something else. Otherwise the phone would end the helper each
  time it is unlocked.

Switching the developer options off switches USB debugging off as well, and a week later the phone forgets the app.

The helper does nothing but wait at a port inside the phone. It only answers this app, which has to prove with
each question that it knows a secret made up for that, and it only runs the few commands listed in `Keeper.kt`. When
the app is uninstalled, it brings the calls back if they are still cut, and leaves.

The app has Android's internet permission since then, because Android wants it even for a connection that stays inside
the phone. It connects to nothing but the phone itself, and the test checks that it never sends a byte to the network.

- While calls are cut you cannot make calls with Jio, maybe not even emergency calls. SMS may come late.
- The calls stay cut when the phone restarts. **To get them back without this app,** open the phone's Access Point
  Names, tap the three dots and then Reset to default.
- If a test call still gets through, there is a stronger way: `cmd phone ims set-ims-service` takes the phone's service
  for calls away from Android until calls are let in again or the phone restarts. That comes from the open app
  [Ghost Mode](https://github.com/Foxlape/GhostMode), whose users report that it worked on one Galaxy and made another
  one restart by itself. If the phone restarts soon after, the app does not use that way again.

Version 1.2 tried to reach the same with a second access point named `Quiet`, added on the phone's own page. A
Galaxy S25 Ultra did not go by it. Where it still is, this version removes it.

## Limits

- Android allows one VPN at a time, so another VPN app and *Cut off apps* cannot be on together.
- A second copy of an app in Dual Messenger, Secure Folder or a work profile is not cut off.
- UPI in Samsung Wallet and some bank apps do not work while developer options are on, and the app's helper needs
  them to run. You can switch them off once the calls are cut. The calls stay cut, and the app switches them on
  again, which takes Wi-Fi, when you let calls in.
- While a SIM is off you cannot make calls with it, and no SMS arrives, so no one-time passwords either. UPI
  apps are tied to the SIM and may ask for the number to be verified again.
- With *Not reachable*, calls to the other SIM are declined if the app is the caller ID app, so those callers
  hear that you are busy. Otherwise they ring.
- The phone has to be unlocked while the app works on the phone's settings pages. The app keeps the
  screen on for that long.
- Once Google Pay has shown "Payments blocked for safety", it wants the phone to be restarted after the
  permission is off.
- Before uninstalling the app, switch *Stop phone calls* off. Otherwise the SIMs stay off until you switch them on in
  the phone's SIM manager. Calls that were cut come back by themselves within two minutes, but only if the phone has not
  restarted since. If it has, reset the access points as described above.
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
does, which apps may press things on the screen. To cut only the calls, the app sets itself up on Android's real
settings pages, from a phone without developer options to the calls being cut, with access points like those of a Jio
SIM. GitHub runs all that for every change, on Android 16 and Android 17. The emulator has only one SIM. What
happens with two, and how Samsung's way to the developer options differs, is checked with pretend phones in the unit
tests.

| Folder | What is in it |
| --- | --- |
| `app/src/main/java/.../apps` | Which apps are cut off, and the VPN that does it |
| `app/src/main/java/.../calls` | Declining calls, working the phone's settings pages, and cutting only the calls |
| `app/src/main/java/.../debugging` | Pairing with the phone's wireless debugging and running commands over it |
| `app/src/main/java/.../keeper` | The helper that the phone's debugging starts, and how the app talks to it |
| `app/src/main/java/.../ui` | The screens |
| `app/src/debug` | A test screen for screenshots, not part of the released app |
| `ci` | The emulator test, and the copies of Samsung's pages |
