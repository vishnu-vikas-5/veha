# Veha

Offline, multi-hop, end-to-end encrypted messaging for Android. Messages hop from
phone to phone with no internet, router or server. The name comes from the Latin
*veho*, "I carry".

**Status: stage 1 of 5.** The core library, simulator and replay viewer exist.
There is no Android app yet, and nothing has run on real phones. The cryptography
uses libsodium, but the design has had no independent security review.

## Layout

| Folder | What it is |
|---|---|
| `core` | Pure Kotlin: envelope, encryption, relaying, storage interfaces. No Android dependencies. |
| `sim` | Runs many real core nodes on a virtual clock and compares routing methods. |
| `results` | Output of the last simulator run, including `replay.html`. |
| `docs/DESIGN.md` | Decisions, message format, and what relays can still learn. |

## Run it

Needs JDK 21 or newer.

```bash
./gradlew test
```

```bash
./gradlew :sim:run
```

The second command rewrites `results/` using 10 seeds. Open `results/replay.html`
in a browser. It works with no network. For fewer seeds or one scenario:

```bash
./gradlew :sim:run --args="3 bridge"
```

The JVM SQLite stores are for tests and are **not encrypted**. The Android app will
use an encrypted database.

## Fonts

The replay viewer embeds Sora and Inter under the SIL Open Font License. The
licences are in `sim/src/main/resources/fonts`.
