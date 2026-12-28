# Threat model

What Veha protects, what it does not, and what is still unproven. The cryptography
comes from libsodium, but nobody independent has reviewed how Veha uses it. The
Android parts have run on an emulator, not on real phones.

## At a glance

| Threat | Protected | Not protected |
|---|---|---|
| Relay reads messages | Yes. Sealed to the recipient's key. | Size bucket, timing and existence are visible. |
| Relay changes a message | Yes. Two signatures; altered copies are dropped. | The hop count is not signed, so it can be falsified. |
| Relay drops messages | Partly. Epidemic routing uses other phones if there are any. | If the only path is hostile, nothing arrives. |
| Replay | Yes. Seen-ID cache, signed expiry, unique message IDs. | |
| Spam and flooding | Limited per sender key and per neighbour, plus a storage cap. | New sender keys are free, so many fake senders still waste radio time. |
| Fake identity | Yes, if you scan in person and compare the safety number. | A contact you never verified. |
| Traffic analysis | Little. | See below. |
| Stolen locked phone | Message text, contacts and keys. | Relay metadata, if the phone itself is broken into. |
| Stolen unlocked phone | Nothing, until auto-lock. | Everything on screen and in the app. |

## Spam and flooding

A relay accepts 60 envelopes at once and 120 an hour from one sender key, and 500 at
once and 2,000 an hour from one neighbour. When space runs out, the sender using the
most space loses its oldest envelope first. Your own messages are never evicted.
An attacker can create keys and reconnect under new names to reset both limits. The
storage cap still holds, but other people's messages may be pushed out, and the
attacker can drain battery nearby. Limits reset when the app restarts.

## Fake identities

There is no directory, so nobody can answer for someone else's name. Contacts are
added by QR code, face to face. If a scanned card has a known name but a different
key, Veha stops and warns. Accepting a new key removes the "verified" mark and is
logged. A stranger cannot put a message in your inbox: only contacts can compute the
tag that marks a message as yours. Veha does not hide that you run it.

## Malicious relays

- **Reading:** payloads use `crypto_box_seal`. Relays hold no key.
- **Changing:** the outer signature fails, and phones ask another neighbour. A relay
  that re-signs with its own key is caught by the signature inside.
- **Dropping or delaying:** cannot be detected. No receipt means "not known to be
  delivered", never "lost".
- **Lying about hops:** possible. A falsely low count makes a message travel further
  than intended. The seen-ID cache and the signed expiry still end it. "Delivered,
  3 hops" is a report, not proof.

## Traffic analysis

A nearby radio listener or relay can learn:

- that Veha phones are present, when they talk, and roughly where;
- each envelope's size bucket, creation minute and expiry;
- which envelopes share a sender on the same UTC day;
- which neighbour handed over an envelope. A direct neighbour can often guess that you wrote it.

Several hostile phones that compare notes learn more. Bluetooth and Wi-Fi hardware
can also be tracked by means outside Veha. Do not rely on Veha to hide that you are
communicating.

With spray-and-wait routing, asking for a phone's last copy also shows that you are
the recipient. The app uses epidemic routing, which does not do this.

## No forward secrecy

If someone gets your long-term key, they can read every message to you that they
captured earlier. Schemes that prevent this need frequent two-way exchanges, which
phones that rarely meet cannot rely on.

## Stolen locked phone

There are two encrypted databases.

- **Private** (identity, contacts, chats, security log): its random key is wrapped
  with your PIN through Argon2id and a secret in the Android Keystore. Copied files
  cannot be guessed on another computer. Wrong PINs cause delays that grow to an hour,
  and restarting does not shorten them.
- **Relay** (sealed envelopes, seen IDs, times you met other phones, tag keys): its key
  needs no PIN, because a phone in a pocket must keep relaying. Someone who takes full
  control of the phone can read this metadata and see which stored envelopes are for
  you. They cannot read the text.

Your display name and settings are in the app's private folder without extra
encryption. A six-digit PIN has a million combinations: if the Keystore itself is
defeated, it can be guessed.

## Stolen unlocked phone

Whoever holds it can read and send as you until auto-lock (1 minute after leaving the
app by default). Use "Lock now", or choose "At once". While unlocked, keys are in
memory, so malware with full control of the phone can read everything.

## Shared Wi-Fi

Phones and laptops on the same network announce themselves every few seconds and connect
directly. Anyone on that network can see that Veha is in use, from which address, and can
collect sealed envelopes. They cannot read messages. A public Wi-Fi's owner can block Veha
or watch who connects to whom.

The Android app now holds the internet permission, which Android requires for any network
connection. Veha contacts no server, but Android itself no longer guarantees that. An
earlier version could make that promise.

## Laptops

- There is no Keystore, so a passphrase of at least 12 characters replaces the PIN. It is
  stretched with Argon2id using 256 MB. Someone who copies the files can guess offline for
  as long as they like, so a weak passphrase will fall.
- Both databases stay closed until the passphrase is entered. After "Lock now" the chats
  are closed again, but the relay database stays open so that messages keep moving.
- The display name and settings are not encrypted.
- Other programs running under your account can read Veha's memory while it is unlocked.
- Codes can be pasted as text. A code sent through someone else could be swapped, so a new
  contact stays "not verified" until you compare the 60 digits.

## Backups

A backup file is only as strong as its passphrase. It is stretched with Argon2id, but
a short or common phrase can still be guessed by someone who has the file.

## Clocks

Expiry trusts the phone's clock. A phone set far ahead drops messages early. One set
far behind refuses messages that seem to come from the future.
