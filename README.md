# Create: Off-Site

Control your [Create](https://modrinth.com/mod/create) factory from your real phone. Off-Site adds one item, the **Off-Site Link**, and serves a small web page from your Minecraft server, so there is no app to install.

![The Off-Site Link in hand](docs/in-hand.png)

- **Switches:** turn anything on a Redstone Link on or off.
- **Stock:** see and search everything in a Create stock network, with item pictures.
- **Low-stock warnings:** set a minimum for an item, and the page flags it when you drop below.
- **Sensors:** read the signal on a Redstone Link, such as how full a tank is.
- **Orders:** pick items on your phone and have them packaged and sent to an address.
- **Trains:** see where your trains are and where they are headed.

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
- Any switch can be turned into a sensor, or back, from its ••• menu on the phone. It starts switched off.
- To set a low-stock warning, tap the item in its stock list. Warnings show on the page while it is open; they are not push notifications.
- Clipboard addresses follow Create's own rule: every unticked line that starts with `#`. If you change the clipboard, right-click it again to add the new ones.
- Orders are all or nothing. If there isn't enough in stock, or the packagers are backed up, nothing is sent.
- One order can hold 9 different items and up to 100 packages.
- You see the trains you assembled yourself.
- Machines in unloaded chunks don't run, and their stock can't be counted. Use a chunk loader for anything you want to reach while nobody is nearby.

## Settings

In `config/offsite-common.toml`:

| Setting | Default | Meaning |
| --- | --- | --- |
| `port` | `25590` | Port for the page. Restart to apply. |
| `localNetworkOnly` | `true` | Refuses connections from outside private address ranges |
| `operatorsOnly` | `false` | Only operators can use the item or a linked phone |

## Security

- The page uses plain HTTP. **Don't forward the port to the internet.** To use it away from home, use a VPN or an HTTPS reverse proxy.
- `localNetworkOnly` is a safety net, not a firewall. A proxy or some Docker setups can make outside traffic look local.
- Codes work once and expire after 5 minutes. Ten wrong codes in a minute block linking for up to a minute.
- Players only see and control what they added themselves. Networks locked by someone else stay locked.

## Building

Needs Java 21.

```
./gradlew build                # jar in build/libs, runs the unit tests
./gradlew runGameTestServer    # tests against a real server with Create
```

## License

[MIT](LICENSE). Not affiliated with the Create team.
