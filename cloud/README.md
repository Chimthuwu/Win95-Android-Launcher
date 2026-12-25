# Win95 Anywhere: the rendezvous service

Lets a paired phone reach its PC from another network. Deployed for this project **without the TURN
relay**: direct connections only. Checked once with a phone on 4G reaching a PC on home Wi-Fi; networks
that block direct connections will fail until the relay is set up. A PC app with no service configured
shows nothing about this.

## How it works

1. **Pairing (same Wi-Fi, once).** The phone presses Connect in Network Neighborhood. Inside the
   existing code-encrypted exchange, the phone and PC swap permanent ECDSA P-256 public keys, and the PC
   tells the phone this service's address. The private keys stay in Android's keystore and, on the PC,
   encrypted with Windows DPAPI.
2. **Presence.** With "Also allow from anywhere" ticked, the PC holds an outbound WebSocket to the
   service and lists which phone keys may reach it. No inbound port is opened.
3. **Connecting.** The phone tries Wi-Fi first. Otherwise it sends a signed WebRTC offer through the
   service; the PC checks the signature against its own list and returns a signed answer.
4. **Media.** WebRTC picks a direct path if the networks allow one (STUN), or the TURN relay. Either
   way the screen and input are encrypted end to end (DTLS); a relay only forwards ciphertext.

## Security

- Opt-in on the PC, separate from Wi-Fi control. A banner shows whenever a phone is in control.
- Knowing a PC's id is not enough: requests need a paired phone's private key and a one-use challenge.
  The PC also checks every offer itself, including that it is recent and not repeated.
- The phone accepts only answers signed by its PC, so the service can't put itself in the middle.
- **Remove** on the PC cuts a phone off at once. **New code** removes every phone.
- `ENROLL_SECRET` limits the service to your own PCs, so strangers can't use your TURN allowance.
- Editing the launcher (icons, files) stays Wi-Fi only; it is not sent through this service.

## Deploying

Needs a Cloudflare account and `wrangler` (signed in with Workers permission).

```
cd cloud
wrangler deploy
wrangler secret put ENROLL_SECRET        # a long random string
```

For the relay (recommended: many mobile networks block direct connections), create a TURN key in the
dashboard under **Realtime > TURN Server** (not an SFU app: its App ID and token are rejected), then:

```
wrangler secret put TURN_KEY_ID
wrangler secret put TURN_KEY_API_TOKEN
```

Then hand the PC app the address, once, by saving `%APPDATA%\\win95-launcher-bridge\\anywhere.json`:

```json
{ "url": "https://win95-anywhere.<your-subdomain>.workers.dev", "secret": "the ENROLL_SECRET" }
```

Restart the app (it stores the secret encrypted and deletes the file), tick the new box, and press
Connect on the phone once on Wi-Fi.

## Cost (Cloudflare's published prices, December 2026)

| Part | Free | Beyond |
|---|---|---|
| Workers and Durable Objects (SQLite class) | 100,000 requests a day | requests fail until the next day on the free plan |
| STUN | free | |
| TURN relay | 1,000 GB a month | $0.05 per GB |

One PC uses a few hundred requests a day. Only relayed sessions use TURN: at the 12 Mbit/s cap that is
about 5 GB an hour at most. No domain or DNS set-up is needed (`workers.dev` address).

## Testing

`cd desktop`, then `npm run test:anywhere` (service and PC client) and
`npx electron test/remote-e2e.js --anywhere` (real screen stream through a local copy of the service).
These run on one machine. **They do not prove NAT traversal or the relay**; only a real phone on mobile
data can.

## Troubleshooting

- *PC shows offline:* it must be on and awake, the desktop app running, both boxes ticked.
- *"This phone is not allowed":* pair again on Wi-Fi (Connect).
- *"Clocks disagree":* set both to automatic time.
- *Connects at home but not away, with "offline" nowhere:* the network blocks direct paths; set up TURN.

## Limits

Each address gets 40 requests a minute per PC. The counts live in memory only.

The PC must already be on (no wake-on-LAN). One phone at a time. Changing network reconnects from
scratch, which takes a few seconds. One monitor at a time (Screen 1/2 steps through them), no sound, and
Windows won't let it control the lock screen or UAC prompts.
