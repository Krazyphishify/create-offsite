# Create: Off-Site

Control your [Create](https://modrinth.com/mod/create) factory from your real phone. Off-Site is a server-side NeoForge mod that serves a small web page, so there is no app to install.

- **Switches:** turn anything on a Redstone Link on or off.
- **Stock:** see and search everything in a Create stock network.

Early version: it has automated tests, but little real-world play yet. Back up your world first.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1.219 or newer
- Create 6.0.10 or newer (6.0.x)
- Only the server needs the mod. It also works in singleplayer.

## Setup

1. Put the jar in the server's `mods` folder and start the server.
2. Make sure your phone can reach port `25590` on the server. If the server runs in Docker, that port has to be published.
3. In game, as an operator, run `/offsite link`.
4. On your phone, open `http://<server address>:25590` and enter the code.

To get an app icon, use your browser's "Add to Home Screen".

## Adding things

Look at a block and run `/offsite add <name>`:

| Look at | You get |
| --- | --- |
| Redstone Link | A switch on that link's frequency |
| Stock Link or Stock Ticker | A stock list of its network |

| Command | What it does |
| --- | --- |
| `/offsite list` | Shows what's on your phone |
| `/offsite remove <name>` | Takes something off it |
| `/offsite unlink` | Logs out all your phones |

Good to know:

- A switch works like an invisible Redstone Link transmitter where the original link stands, with the same range. It keeps working if you break that link.
- It keeps the frequency the link had when you added it. If you retune the link, remove the switch and add it again.
- If another transmitter on the same frequency is on, switching yours off won't cut the power.
- Machines in unloaded chunks don't run, and their stock can't be counted. Use a chunk loader for anything you want to reach while nobody is nearby.

## Settings

In `config/offsite-common.toml`:

| Setting | Default | Meaning |
| --- | --- | --- |
| `port` | `25590` | Port for the page. Restart to apply. |
| `localNetworkOnly` | `true` | Refuses connections from outside private address ranges |
| `operatorsOnly` | `true` | Only operators can link or use a phone |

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
