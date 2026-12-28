# Hardware test: does a message really hop?

You need three Android 10 or newer phones with Google Play Services: **A**, **B**
and **C**. Allow about 40 minutes. None of this has been run yet, so write down what
really happens.

## Install

Turn on USB debugging on each phone, connect it, then:

```bash
./gradlew :android:installDebug
```

On each phone: create an identity, allow the permissions, and in Settings let Veha run
in the background. Then turn on airplane mode and turn Bluetooth and Wi-Fi back on.
This proves no internet is involved.

## 1. Add contacts

Only A and C need each other. On A open Contacts, My code; scan it from C. Then the
other way round. Compare the safety numbers and tap "They match" on both. B must not
be a contact of either.

- [ ] Both show "Verified in person"

## 2. Direct delivery

A and C in the same room, app open. A sends "direct".

- [ ] C shows it once. A shows **Delivered · 1 hop**
- Seconds taken: ____

## 3. Find the range

Turn relaying off on B by force-stopping Veha. Walk C away from A until A's Mesh screen
stops showing any phone for 4 minutes. Walls help. Use a spot at least half as far again.

- Distance: ____

## 4. Delivery through B

1. Open Veha on B. Keep C out of A's range, as found above.
2. A sends "through B". With no phone in range, A must show **Queued**.
3. Stand B next to A for 2 minutes. A must change to **Relayed · 1 hop**. B's Mesh screen
   must show one more message under "Carried for others".
4. Walk B to C and wait 2 minutes.
   - [ ] C shows "through B" once
5. Walk B back to A and wait 2 minutes.
   - [ ] A shows **Delivered · 2 hops**

"Delivered · 1 hop" means A and C were in range after all. Move further and repeat.

## 5. Relaying while locked

Repeat step 4 with B locked, screen off, in a pocket. Searches are less frequent when
the app is closed, so wait up to 6 minutes at each end.

- [ ] It still arrives. Minutes at each end: ____ / ____

## 6. A line in place

Put B halfway between A and C so it reaches both. Send five messages each way.

- [ ] All ten arrive once, each with 2 hops. Slowest: ____

## 7. Restart

Restart B while it carries a message, unlock the phone once, and do not open Veha.

- [ ] It still delivers

## If something fails

Note the phone model, Android version, which step, and what the Mesh screen said (Live,
Resting or Off). Never send logs from someone else's phone without asking them.
