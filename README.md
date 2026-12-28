# Veha

**[Download for Android, Mac and Windows](https://veha-six.vercel.app)**

An offline messaging app for Android phones and for laptops. Messages hop from phone to phone, encrypted end
to end, with no internet, router, server or phone number. The name comes from the Latin
*veho*, "I carry".

**Status:** the phone app runs on an Android 16 emulator, and the laptop app on a Mac.
**Nothing has run on real phones yet, and sending between phones is untested.** The
security design has had no independent review.

## How it works

You add someone by scanning each other's code in person. When you send a message, your
phone seals it for them and hands copies to Veha phones nearby. Those phones carry it on
and pass it along until one meets the recipient. Carriers cannot read it. A sealed
receipt finds its way back to you.

Your phone knows only about its own handoff until that receipt arrives. So Veha shows
"Relayed · 1 hop", then the full count once delivered.

## Build

Needs JDK 21 or newer and the Android SDK (platform 36).

```bash
./gradlew :android:assembleDebug
```

The phone app needs Android 10 or newer. Finding phones directly needs **Google Play
Services**, which provides Nearby Connections. Without it, only devices on the same Wi-Fi
or hotspot are found.

Veha uses no server. It does hold Android's internet permission, because Android asks for
it even for connections that stay on your own Wi-Fi.

## Laptop app

```bash
./gradlew :desktop:run
```

Laptops reach other devices over the **same Wi-Fi or hotspot**; the internet can be down.
They have no Nearby Connections, so a laptop and a phone with no shared network cannot talk
directly. A laptop carries messages for others only while Veha is open.

To make an installer to share, use a standard JDK 21 such as Eclipse Temurin, not
Homebrew's:

```bash
./gradlew :desktop:packageDmg -Pveha.jdk=/path/to/jdk
```

Each system builds only its own installer: `packageDmg` on a Mac, `packageExe` on Windows,
`packageDeb` on Linux. GitHub builds the Windows one (`windows.yml`) and
checks that it installs and opens (`windows-install.yml`). The Linux build has
not been tried. The Mac app is not
signed by Apple, so other Macs warn before opening it.

## Test

```bash
./gradlew test
```

```bash
./gradlew :sim:run
```

```bash
./gradlew :android:connectedDebugAndroidTest
```

The first runs the core, simulator and interface tests. The second compares routing
methods and writes `results/`, including `replay.html`. The third needs a phone or
emulator and **erases Veha's data on it**.

`EngineTest` needs a fresh install, so clear the app's data before running it.

| Part | Computer | Emulator, Android 16 | Real phone |
|---|---|---|---|
| Encryption, relaying, limits, receipts | Tested | Tested | |
| PIN, lockout, Keystore, fingerprint | Logic tested | Tested, simulated finger | Untested |
| Encrypted databases, backup file | Queries tested | Tested | Untested |
| Screens, Tamil text, contrast, touch sizes | Tested | Looked at | Untested |
| Camera scanner | | Opens; no code scanned | Untested |
| Background service, start after reboot | | Starts | Untested |
| Nearby Connections, hops, battery | | Not possible | **Untested** |
| Shared Wi-Fi link | Tested, including a hop through a third laptop | Not tried | **Untested** |

The laptop tests run whole apps over the computer's real network. Typing a passphrase into
the packaged Mac app has not been checked by a test.

## Folders

| Folder | What it is |
|---|---|
| `core` | Kotlin library with no Android code: messages, encryption, relaying, storage |
| `shared` | Screens and models used by both apps |
| `lan` | The shared Wi-Fi link |
| `jvm` | Encrypted database and libsodium for computers |
| `desktop` | The laptop app. `desktop/screenshots` shows it. |
| `sim` | Runs many real core nodes on a virtual clock |
| `android` | The app. `android/screenshots` shows every screen. |
| `site` | The download page |
| `docs` | [Design](docs/DESIGN.md), [hardware test](docs/HARDWARE_TEST.md), [battery guide](docs/MEASURING_BATTERY.md) |

Read the [threat model](THREAT_MODEL.md) before trusting Veha with anything important.

## Why there is no iPhone version

iOS suspends apps soon after they leave the screen and does not allow a permanent
background relay. Background Bluetooth is limited: advertising changes form and other
devices can miss it. When last checked, Google's Nearby Connections on iOS worked over a
shared Wi-Fi network, not
the direct links Veha needs. An iPhone could take part while the app is
open, but it could not carry messages in a pocket, which is the whole idea.

## Not included

Group chats, files, photos and voice. An online account with encrypted
backup on Supabase is a possible later stage. It has not been started, and it would hold
only encrypted data.

## Fonts

Plus Jakarta Sans and Noto Sans Tamil are bundled under the SIL Open Font License. The
licences are in `android/src/main/assets/licenses` and `sim/src/main/resources/fonts`.
