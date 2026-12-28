# Veha design

Offline, multi-hop, end-to-end encrypted messages for Android. Phones carry each
other's messages. There is no server and no router.

## Decisions agreed before building

| Question | Decision | Cost |
|---|---|---|
| A locked phone must still relay, but the database key needs authentication | Two encrypted databases. The **relay** database (sealed envelopes, seen IDs, encounters) works while locked. The **private** database (identity, contacts, chats, receipts, security log) needs an unlock. | A thief who gets into a locked phone could see relay metadata, not message text. Delivery receipts wait for the recipient to unlock. |
| The sender cannot see hops as they happen | "Relayed 1 hop" after a real, acknowledged handoff. The true count appears when the receipt arrives. | The app cannot show remote progress live. The simulator replay can. |
| Relays verify signatures, which needs a sender key | The outer signature uses a key that changes every UTC day. The permanent identity signature is inside the encrypted payload. | Relays can link one sender's messages within a day. Spammers can mint keys, so there are per-neighbour limits too. |

**Online stage (later, optional):** Supabase is the chosen service for the online
account and encrypted backup. It will store end-to-end encrypted blobs only. It
does not replace the on-phone database, because the app must work with no internet.
It has not been started.

## Envelope

Signed by the sender's daily key, so relays cannot change it unnoticed:
version, random 128-bit message ID, creation time (rounded down to the minute),
expiry, hop limit (default 7), recipient tag, daily public key, sealed payload.

Not signed, because every relay changes it: the hop count. Remaining TTL is
`hop limit - hop count`. A malicious relay can lower the hop count. The signed
expiry and the dedupe cache still bound the spread.

A copy can use up its hops on a long route, and dedupe would then block one that
came a shorter way. The simulator showed this losing messages, so summaries carry the
hop count and a phone holding a worn-out copy adopts a neighbour's lower count. The
hop total shown on delivery is therefore the best known route, not a proof of the
exact path.

**Dedupe uses a digest, not the message ID.** The digest is BLAKE2b-128 over the
signed bytes. With the bare ID, a malicious relay could publish a different
envelope under the same ID and make other phones ignore the real one. The user's
message list is separately unique by contact and message ID.

## Cryptography

All primitives come from libsodium through lazysodium. Nothing here has had an
independent security review.

| Purpose | Primitive |
|---|---|
| Identity | Ed25519 signing pair and X25519 encryption pair |
| Payload | `crypto_box_seal` to the recipient |
| Sender authenticity | Ed25519 inside the payload, over the envelope header, the recipient's keys and the content |
| Relay check | Ed25519 with a daily key derived by keyed BLAKE2b |
| Recipient tag | Keyed BLAKE2b over the message ID and sender. The key comes from the X25519 shared secret of the two contacts. |
| Safety number | BLAKE2b-512 over both public identities, shown as 60 digits |

The tag is different for every message, and only the two contacts can compute it.
Payloads are padded to size buckets.

**No forward secrecy:** someone who steals a recipient's long-term key can read
captured messages sent to it. Ratchets need a two-way exchange that is not
available when phones rarely meet.

## What relays still learn

- That traffic exists, when it passes, its size bucket, its creation minute and expiry.
- The hop count, which hints at how near the sender is.
- Which envelopes share a sender on the same UTC day.
- Which neighbour handed over an envelope. A direct neighbour can often guess the sender.
- With spray-and-wait only: a phone holding its last copy hands it only to the
  recipient, so the asking phone reveals that the message is for it. Epidemic
  routing does not have this leak.

## Routing

When phones meet they swap summaries, request what they lack, transfer and
acknowledge.

- **Epidemic:** every phone keeps and offers a copy.
- **Spray-and-wait (binary):** a message starts with L copies. Each handoff gives
  away half. A phone with one copy waits to meet the recipient.

Both share: dedupe, hop limit, 48-hour default expiry, per-sender and
per-neighbour rate limits, and a storage cap.

**Eviction rule:** expired envelopes go first. Then the sender using the most
carried space loses its oldest envelope. My own messages, and messages addressed
to me, are never evicted. If they fill the cap, new sends fail with a clear error
and new relay traffic is refused.

**The app uses epidemic routing.** In the simulator it delivered everything, while
spray-and-wait stranded messages whenever phones stayed still.

**Receipts** are ordinary sealed messages, so relays cannot tell them apart.

## Search schedule

Search windows start at fixed clock minutes on every phone, and longer periods are
multiples of shorter ones. Two phones that have never met therefore search at the same
time. A test checks every pair of schedules with clocks 10 seconds apart.

## Two kinds of link

| | Nearby Connections | Shared Wi-Fi (`lan`) |
|---|---|---|
| Between | Phones | Phones and laptops |
| Needs | Google Play Services | The same Wi-Fi or hotspot |
| Finds others by | Google's service | A small local announcement every 3 seconds, by multicast and broadcast |

Both carry the same frames into the same node, so a message can cross from one to the
other. On phones the Wi-Fi link runs only during search windows, and closes after 20 quiet
seconds. Links have no encryption of their own; envelopes protect themselves.

## Fourth status

A message whose envelope ran out of time shows "Expired". The three statuses in the
brief have no honest word for that case.
