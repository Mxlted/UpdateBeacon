# UpdateBeacon for Minecraft 26.4.1

UpdateBeacon is a server-side Fabric mod that looks up your installed mods on Modrinth and tells you which ones have updates. It can also download and install those updates, and go back to the previous version if one causes trouble.

This is an unofficial port of [UpdateBeacon](https://modrinth.com/mod/update-beacon) 1.2.0 by FinnDog.

## Install

You need a server with Minecraft 26.4.1, Fabric Loader 0.20.1 or newer, Fabric API, and Java 25 or newer.

Download the jar from the [releases page](https://github.com/Mxlted/UpdateBeacon/releases), put it in the server's `mods` folder and remove any other UpdateBeacon jar. Players don't need to install anything.

## How to use it

The mod checks for updates when the server starts. Any updates it finds are shown in the console, and to operators when they join.

To install updates:

1. Run `/updatebeacon check` to see what is available.
2. Run `/updatebeacon download`. Each file is checked against the SHA-512 checksum from Modrinth. If it doesn't match, or if there is no checksum, the update is not installed.
3. Run `/updatebeacon apply` to restart the server after a countdown, or stop the server yourself. The updates are installed once the server has stopped.

If an update causes trouble, run `/updatebeacon rollback <mod>` and restart the server the same way. The update will then be offered again. To prevent that, run `/updatebeacon pin <mod>`.

### Commands

All of these need permission level 2 or the server console.

| Command | What it does |
| --- | --- |
| `/updatebeacon check` | Looks for updates now. |
| `/updatebeacon list` | Shows the updates found by the last check. |
| `/updatebeacon info <mod>` | Shows the versions, the link and the first lines of the changelog of one update. |
| `/updatebeacon download` | Downloads all updates and stages them, which means they are installed at the next stop. |
| `/updatebeacon staged` | Shows what is staged. |
| `/updatebeacon apply [seconds]` | Announces a restart, counts down (5 minutes unless you give 10 to 3600 seconds), then installs what is staged and restarts the server. |
| `/updatebeacon apply cancel` | Stops the countdown. |
| `/updatebeacon rollback <mod>` | Stages the version that was replaced last. |
| `/updatebeacon pin <mod>`, `unpin <mod>` | Keeps a mod at its current version, or lets it update again. |
| `/updatebeacon ignore <mod>`, `unignore <mod>` | Leaves a mod out of the update checks, or includes it again. |
| `/updatebeacon channel <mod> <release/beta/alpha/any>` | Only offers updates that are at least this stable. |
| `/updatebeacon scan` | Shows for each installed mod whether its jar is known to Modrinth. |
| `/updatebeacon reload` | Reads the config file again. Staged updates are kept. |

Pinning or ignoring a mod also holds back an update that is already staged. Rollbacks are still installed.

### Restarting the server

`/updatebeacon apply` starts the server again with the first of these scripts that it finds in the server folder:

- Windows: `run.bat`, `start.bat`, `restart.bat`, `startup.bat`
- Linux: `run.sh`, `start.sh`, `restart.sh`, `startup.sh` (the script has to be executable)

Without such a script, the server only stops.

If your script restarts the server by itself whenever it stops, don't use `apply`, because the server would be started twice. Stop the server instead. On Windows, also let the script wait about five seconds before it restarts the server, so that the updates can be installed first.

## Config

The config file is `config/updatebeacon.toml`. It is created when the server starts for the first time. Run `/updatebeacon reload` after changing it. Write lists on one line, and put comments on lines of their own, not after a value.

| Setting | Default | Meaning |
| --- | --- | --- |
| **`[general]`** | | |
| `enabled` | `true` | Turns the mod on or off. |
| `check_on_startup` | `true` | Checks for updates when the server starts. |
| `check_interval_minutes` | `0` | Also checks regularly, every so many minutes. `0` turns this off. The time an empty server spends paused doesn't count. |
| **`[ignore]`** | | |
| `mod_ids` | `[]` | Mods to leave out, for example `["lithium", "spark"]`. |
| `quiet_when_no_updates` | `true` | Reports nothing if there are no updates. |
| **`[console]`** | | |
| `enabled` | `true` | Reports updates in the console. |
| **`[chat]`** | | |
| `enabled` | `true` | Reports updates in the chat. |
| `ops_only` | `true` | Only shows them to operators. |
| `permission_level` | `2` | Only shows them to players with at least this permission level. |
| **`[downloads]`** | | |
| `auto_download` | `false` | Downloads and stages updates as soon as a check finds them. |
| `auto_apply` | `false` | Has no effect. Staged updates are always installed when the server stops. |
| `backup` | `true` | Keeps the replaced jars. Rollbacks need them. |
| `allowed_mod_ids` | `[]` | Only downloads updates for these mods. Empty means all. |
| `apply_countdown_seconds` | `300` | Length of the countdown for `/updatebeacon apply`. |

`[mod_policy]` and `[mod_pins]` hold what you set with the `channel` and `pin` commands.

To send updates to a Discord channel, add a webhook. For other services, use the format `generic_json`. You can add more than one.

```toml
[[webhooks]]
url = "https://discord.com/api/webhooks/..."
format = "discord_embed"
```

## Good to know

- Only mods whose exact jar is on Modrinth can be checked.
- This port is not on Modrinth, so it can't tell you about its own updates.
- Backups are kept in `.updatebeacon/backup` in the server folder. The mod never deletes them, so clear out old ones now and then.
- `.updatebeacon/history.log` lists which updates were found, downloaded and rolled back.
- To only check for updates, for example in a script, start the server with `-Dupdatebeacon.ci`. It stops after the check with exit code 0 (up to date), 1 (updates available) or 2 (the check failed).

## Changes from the original 1.2.0

- Runs on Minecraft 26.4.1.
- Rollback brings back the previous version, even if the update changed the jar's file name.
- Staged updates and rollbacks are no longer forgotten after `/updatebeacon reload`, or when more updates are downloaded.
- If a check fails, the mod says so instead of "All mods are up to date."
- `/updatebeacon scan` shows the installed version instead of the newest one.
- A cancelled `/updatebeacon apply` countdown no longer comes back when you start a new one.
- An old jar stays in place if its backup can't be saved.
- Pinning a mod no longer deletes a webhook that comes last in the config file.
- Updates without a checksum on Modrinth are not downloaded.
- If the file name of an update contains unusual characters, the jar is saved as `<mod id>.jar` instead.
- Windows: stopping the server also installs staged updates, not only `/updatebeacon apply`.
- Windows: updating works if the server folder or a jar has accents, `&` or similar characters in its name, and if the server was started from Git Bash.

## Building

With JDK 25, run `./gradlew build`. The jar ends up in `build/libs`.

## Credits and license

UpdateBeacon was made by [FinnDog](https://modrinth.com/mod/update-beacon) and is available under the [MIT License](LICENSE), which also applies to this port. The first commit contains the code as it was decompiled from the original Fabric jar for Minecraft 26.3. Everything after that is the port.
