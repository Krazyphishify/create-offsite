# Create: Off-Site

Control your [Create](https://modrinth.com/mod/create) factory from your real phone. Off-Site adds one item, the **Off-Site Link**, and serves a small web page from your Minecraft server, so there is no app to install.

![The Off-Site Link in hand](docs/in-hand.png)

![The phone page: switches, stock and trains](docs/phone.png)

- **Switches:** turn anything on a Redstone Link on or off.
- **Stock:** see and search everything in a Create stock network, with item pictures.
- **Low-stock warnings:** set a minimum for an item, and the page flags it when you drop below. Phones can get a notification too.
- **Sensors:** read the signal on a Redstone Link, such as how full a tank is.
- **Orders:** pick items on your phone and have them packaged and sent to an address.
- **Saved orders:** keep an order and send it again with one tap.
- **Trains:** see where your trains are and where they are headed, and pause or resume their schedules.
- **Recipes:** pick something to make and order its ingredients, without JEI or a Stock Keeper.
- **Sharing:** let friends use your setup from their own phones.

Early version: it has automated tests, but little real-world play yet. Back up your world first.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1.219 or newer
- Create 6.0.10 or newer (6.0.x)
- **Both the server and every player need the mod.** It also works in singleplayer.

## Setup

1. Put the jar in the `mods` folder of the server and of each player, and start the server.
2. Make sure your phone can reach port `25590` on the server. If the server runs in Docker, that port has to be published.
3. Craft an Off-Site Link: a transmitter on top, brass ingots either side of an electron tube in the middle row, and a cogwheel below.
4. Right-click with it. On your phone, open `http://<server address>:25590` and enter the code it shows.

To get an app icon, use your browser's "Add to Home Screen".

## Using the Off-Site Link

| Do this | To |
| --- | --- |
| Right-click a Redstone Link that receives | Add a switch on its frequency |
| Right-click a Redstone Link that sends | Add a sensor that shows its signal |
| Right-click a Stock Link or Stock Ticker | Add its network's stock list |
| Right-click a placed Clipboard | Add its addresses, to pick from when you order |
| Right-click anywhere else | Get a code to link a phone |
| Sneak and right-click | Open settings: rename, remove, unlink all phones |

You can also rename and remove things on the phone.

Good to know:

- A switch works like an invisible Redstone Link transmitter where the original link stands, with the same range. It keeps working if you break that link.
- If a Create: Aeronautics ship or a contraption carries the link somewhere else, the switch goes with it.
- If you retune a link, right-click it again and its switch moves to the new frequency.
- If another transmitter on the same frequency is on, switching yours off won't cut the power.
- Item pictures are drawn by your own game, so new items show a letter until you're online with your phone open to that list. They are kept in the world's `offsite_icons` folder, and drawn again after you rejoin in case you changed resource packs.
- If several players add the same link, they share one switch: flip it on one phone and it changes on all of them.
- Any switch can be turned into a sensor, or back, from its ••• menu on the phone. It starts switched off.
- To set a low-stock warning, tap the item in its stock list. Notifications are turned on per phone, at the bottom of the Stock tab.
- Clipboard addresses follow Create's own rule: every unticked line that starts with `#`. If you change the clipboard, right-click it again to add the new ones.
- Orders are all or nothing. If there isn't enough in stock, or the packagers are backed up, nothing is sent.
- One order can hold 9 different items and up to 100 packages.
- You see the trains you assembled yourself. A paused train finishes its trip first and waits at that station; it never stops between stations.
- Machines in unloaded chunks don't run, and their stock can't be counted. Use a chunk loader for anything you want to reach while nobody is nearby.

## Recipes

Tap **Order a recipe** in the Stock tab, search for what you want to make, and pick an amount and an address.

- It covers crafting, smelting, stonecutting and Create's machines. Recipes that only have a chance to work aren't listed, and neither are sequenced assembly or other mods' own machines.
- Crafting orders carry the pattern, just like recipes ordered at a Stock Keeper. Send them to a Re-Packager, and have its packages unpacked into your Mechanical Crafters.
- Only items are sent. Fluids and heat are listed, but you have to supply them.
- It doesn't craft missing ingredients for you.

## Sharing

Tap **Sharing** at the bottom of the page and pick a player. They have to be online, or have linked a phone before.

- They see everything on your phone, marked with your name, including what you add later.
- They can flip switches, order, send saved orders and pause trains. They can't rename, remove or change anything.
- They order with your access, so your locked networks work for them too.
- They get your low-stock notifications, if they have notifications turned on.
- It only goes one way, and it isn't passed on: their friends don't see your things.
- Either of you can end it at any time.

## Stream Deck

There's a plugin for Elgato's Stream Deck, for the Stream Deck app 7.1 or newer on Windows and Mac. [Download it](https://github.com/Krazyphishify/create-offsite/raw/main/streamdeck/create-offsite.streamDeckPlugin) and double-click the file to install.

Drag a **Create: Off-Site** action onto a key, then enter the same address you use on your phone and a code from your Off-Site Link. You only link once. The keys are:

- **Switch:** shows if it's on. Pressing it flips it, or always turns it on or off.
- **Sensor:** shows the signal strength.
- **Stock:** shows how many of an item you have, and turns red below your low-stock warning. It can order more when pressed.
- **Saved Order:** sends it.
- **Train:** shows where it's going, and pauses or resumes its schedule.

The key art comes from `python3 streamdeck/art.py`. To work on it, run `node --test streamdeck/test/*.test.js`, and package it with `npx @elgato/cli pack streamdeck/com.krazyphish.offsite.sdPlugin`.

## Settings

In `config/offsite-common.toml`:

| Setting | Default | Meaning |
| --- | --- | --- |
| `port` | `25590` | Port for the page. Restart to apply. |
| `localNetworkOnly` | `true` | Refuses connections from outside private address ranges |
| `publicAddress` | empty | The address to show players in the game, such as `https://offsite.example.com`. Doesn't open anything up by itself. |
| `operatorsOnly` | `false` | Only operators can use the item or a linked phone |

## Security

- The page uses plain HTTP. **Don't forward the port to the internet.** To use it away from home, use a VPN or an HTTPS reverse proxy (see below).
- `localNetworkOnly` is a safety net, not a firewall. A proxy or some Docker setups can make outside traffic look local.
- Codes work once and expire after 5 minutes. After ten wrong codes in a minute, that address has to wait up to a minute. A hundred wrong codes a minute from everybody together pause linking for all.
- Players only see and control what they added themselves, and what a friend shares with them. Networks locked by someone else stay locked.

## Using it away from home

Put the page behind a reverse proxy with HTTPS, and point the proxy at port `25590`. Keep that port itself closed on your router.

- Have the proxy set the `X-Real-IP` header to the visitor's address (nginx: `proxy_set_header X-Real-IP $remote_addr;`). Wrong codes are counted by that address.
- `localNetworkOnly` can stay on if the proxy reaches the server from a private address, which is usual.
- Set `publicAddress`, so the game shows players the right address.

[`docs/offsite.subdomain.conf`](docs/offsite.subdomain.conf) is an example for SWAG.

Anyone can open the page then, but it shows nothing without a linked phone.

## Notifications

Browsers only allow notifications on a secure (HTTPS) address, so set that up first. Then use **Turn on** at the bottom of the Stock tab. You get a test notification right away.

- You hear about an item once, and again only after it was topped up and at least half an hour has passed.
- While part of a storage isn't loaded, its count can't be trusted, so nothing is sent.
- **Brave** blocks them by default: turn on "Use Google services for push messaging" in its privacy settings, and restart it.
- **iPhone and iPad:** add the page to the Home Screen first, and open it from there.
- They travel through the browser maker's own service (Google, Mozilla, Apple or Microsoft), encrypted so that only your phone can read them. The server needs outgoing internet access for this.

## Building

Needs Java 21.

```
./gradlew build                # jar in build/libs, runs the unit tests
./gradlew runGameTestServer    # tests against a real server with Create
```

## License

[MIT](LICENSE). Not affiliated with the Create team.
