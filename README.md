# ChunkDust

A free Paper plugin that clears out the chunks nobody actually uses.

ChunkDust reads each chunk's `InhabitedTime` (how long players have been near it) straight from the region files. Chunks below a threshold you set, for example 5 minutes, get deleted and regenerate fresh if someone ever goes back. Anything protected by a claim plugin is never touched. Every trim starts with a dry-run preview and needs a confirm.

> **Status:** in development. There is no release yet, and commands or config may still change.

---

## Features

- Deletes unused chunks by `InhabitedTime`, from inside the server. No stopping the server by hand.
- Optional extra rules per world: how long ago a chunk was last visited, which Minecraft version last saved it, its generation status, distance from spawn and more.
- Keeps chunks with things worth keeping, like named or tamed mobs, villagers, item frames and armor stands (optional).
- Keeps claimed land safe: GriefDefender, GriefPrevention and WorldGuard. Lands, Towny, HuskClaims, Residence and PlotSquared are planned.
- Built-in protections too: spawn radius, manual zones, force-loaded chunks, player logout and respawn points.
- Dry-run scans with a full report of what would be deleted and why each kept chunk was kept.
- Per-world settings (threshold, radius limits, on/off).
- Safe to restart or crash mid-trim: the next startup finishes the interrupted work, so region, entity and POI files never end up half-edited.
- Commands **and** an in-game menu.
- Cleans up `region`, `entities` and `poi` together, so no ghost mobs or old villager job sites show up after regen.

---

## How it works

1. **Scan.** `/dust scan` reads the region files without changing anything and tells you how many chunks would go.
2. **Queue.** `/dust run` scans again, takes a snapshot of every claim and protected area, shows how many chunks would go and gives you a code for `/dust confirm`. When the server stops, the protected areas are read once more and anything new is added, so claims made and logouts after you queued are safe too.
3. **Restart.** On the next startup, before any world loads, ChunkDust checks every chunk again and removes the unused ones.

Trims run at startup because the server keeps region files open while worlds are loaded. Editing them live is how worlds get corrupted.

> **Back up your worlds before your first trim.** Deleted chunks are gone for good. ChunkDust doesn't make backups itself, so use your host's backup tool or copy the world folders while the server is stopped.

---

## Requirements

- Minecraft 1.20.6, 1.21.x or 26.x.
- Paper or a Paper fork (Purpur, Leaf and so on), or Folia.
- Claim plugins are optional. ChunkDust picks up whichever ones are installed.

---

## Installing

1. Download the latest `ChunkDust-<version>.jar` from the [Releases page](https://github.com/ZorveDaFolf/ChunkDust/releases) and drop it into `plugins/`.
2. Start the server once so the config gets created.
3. Open `plugins/ChunkDust/config.yml` and turn on the worlds you want trimmed. Every world is **off** until you turn it on.
4. Run `/dust providers` to check your claim plugins were found.
5. Run `/dust scan` and read the report before trimming anything.
6. Back up your worlds before your first `/dust run`.

---

## Quick start

```
/dust scan world --threshold 5m     see what would be deleted
/dust report                        read the summary again
/dust run world --threshold 5m      queue the trim
/dust confirm <code>                confirm it (the code is shown in chat)
```

Then restart the server. The trim runs during startup and a report is saved to `plugins/ChunkDust/reports/`.

Not sure about a spot? Stand in it and run `/dust check`. It tells you whether that chunk would be deleted and what's protecting it.

---

## What keeps a chunk

A chunk is never deleted while any of these covers it:

- **Spawn radius** and **keep radius** from the config.
- **Protected zones** you add with `/dust protect`. They're saved in `plugins/ChunkDust/zones.yml`.
- **Force-loaded chunks** (`/forceload`).
- **Claims and regions** from GriefDefender, GriefPrevention and WorldGuard, plus a few chunks of padding around each one.
- **Player points:** the area around every player's last logout position and respawn point (bed, respawn anchor or `/spawnpoint`), offline players included. For players who are online, their current position counts.

Scan reports list how many chunks each of these kept, and `/dust check` names the claim, zone or player point that covers your chunk. Every scan starts by saying which claim plugins it found. Run `/dust providers` to see them all and how many areas each one protects.

If a claim plugin, `zones.yml` or the player data can't be read, the scan stops and nothing is deleted. The same goes for a claim plugin that's installed but didn't start. Things you should know about but that don't stop a scan, like a claim plugin you turned off in the config, a claim plugin folder left in `plugins/` without the plugin running, or a protected zone in a world that isn't loaded, show up as warnings in the scan report and in `/dust check`.

---

## Commands

Main command: `/chunkdust`, alias `/dust`. Running `/dust` in game opens the menu.

| Command | What it does |
|---|---|
| `/dust` | Open the menu (in game) or show help (console) |
| `/dust help` | Show help |
| `/dust scan [world\|all] [--threshold 5m]` | Dry run. Scans and saves a report, deletes nothing |
| `/dust scan stop` | Stop a running scan |
| `/dust report [id]` | Show a report summary (latest by default) |
| `/dust report export [id] [json\|csv]` | Save the full per-chunk report to a file |
| `/dust run [world\|all] [--threshold 5m]` | Queue a trim for the next restart. Shows a summary and a confirm code |
| `/dust confirm <code>` | Confirm a queued action. Codes expire after 60 seconds |
| `/dust cancel` | Cancel the pending job |
| `/dust status` | Pending job, last run, last scan and providers at a glance |
| `/dust check` | Check the chunk you're standing in |
| `/dust radius [world] [minTime]` | Smallest circle and square around spawn that holds every chunk above `minTime`. Useful for a Chunky trim |
| `/dust protect here <name> [radiusChunks]` | Protect the chunks around you. The radius is in chunks, default 2 (a 5x5 square) |
| `/dust protect area <name> <x1> <z1> <x2> <z2> [world]` | Protect a rectangle. Corners are block coordinates and are included |
| `/dust protect remove <name>` | Remove a protected zone |
| `/dust protect list` | List protected zones |
| `/dust providers` | Show which claim plugins were found, how many areas each protects and which built-in protections are on |
| `/dust reload` | Reload the config, messages and zones |

Times can be written as `30s`, `5m`, `1h` or `6000t` (ticks). A plain number means seconds.

---

## Permissions

All permissions default to op. `chunkdust.admin` gives everything.

| Permission | Allows |
|---|---|
| `chunkdust.admin` | Everything below |
| `chunkdust.gui` | Opening the menu |
| `chunkdust.scan` | `/dust scan` |
| `chunkdust.scan.stop` | `/dust scan stop` |
| `chunkdust.report` | `/dust report` |
| `chunkdust.report.export` | `/dust report export` |
| `chunkdust.radius` | `/dust radius` |
| `chunkdust.check` | `/dust check` |
| `chunkdust.run` | `/dust run` and `/dust confirm` |
| `chunkdust.cancel` | `/dust cancel` |
| `chunkdust.status` | `/dust status` |
| `chunkdust.providers` | `/dust providers` |
| `chunkdust.protect` | All of the `chunkdust.protect.*` permissions below |
| `chunkdust.protect.list` | `/dust protect list` |
| `chunkdust.protect.add` | `/dust protect here` and `/dust protect area` |
| `chunkdust.protect.remove` | `/dust protect remove` |
| `chunkdust.protect.teleport` | Teleporting to zones from the menu |
| `chunkdust.settings` | Changing settings from the menu |
| `chunkdust.restart` | The "Restart now" button after queueing a trim from the menu |
| `chunkdust.reload` | `/dust reload` |
| `chunkdust.notify` | Getting told when a scan finishes or a trim is queued, cancelled or done |

---

## The menu

`/dust` opens a menu with everything the commands can do:

- **Scan** and **Trim** walk you through it step by step: pick worlds, pick a threshold, look at the preview, confirm. The bar at the top shows where you are, and you can click a finished step to go back to it. The scan keeps running if you close the menu, with a boss bar showing progress.
- **Worlds** lists every loaded world. Click one to change its settings: whether it's on, its threshold, the spawn, keep and max radius, and what happens to unfinished or unreadable chunks. Values a world doesn't set itself say "(default)". Shift-right-click puts a setting back to the default.
- **Check this chunk** shows the chunk you're in, its time and everything that protects it.
- **Protections** lists your zones (click to teleport, shift-right-click to delete) and adds new ones around you. It can also show the built-in protections.
- **Providers** shows each claim plugin's state and area count. You can turn plugins on or off and change their padding there.
- **Settings** has the options that apply to every world.
- **Pending job**, **Last scan** and **History** show what's queued and past reports.

Numbers all work the same way: left-click adds, right-click subtracts, hold shift for bigger steps, and press Q over a setting to type a value in chat. Changes are saved to `config.yml` right away, comments included.

Trims from the menu need a shift-click to confirm. A button you don't have permission for stays visible as gray glass that names the permission.

---

## Configuration

`config.yml` is commented, but the main options are:

| Option | Default | What it does |
|---|---|---|
| `defaults.threshold` | `5m` | Chunks with less time than this get deleted |
| `defaults.keep-spawn-radius` | `256` | Blocks around world spawn that are always kept |
| `defaults.keep-radius` | `0` (off) | Always keep everything inside this circle. `center` is `spawn` or `x, z` |
| `defaults.max-radius` | `0` (off) | Delete everything outside this circle, like a Chunky trim. Protections still win |
| `defaults.delete-unfinished-chunks` | `true` | Remove leftover half-generated chunks |
| `worlds.<name>.enabled` | `false` | Turn trimming on per world |
| `protection.default-padding` | `1` | Extra chunks kept around every claim |
| `protection.providers.<plugin>` | on | Turn a claim plugin integration on or off, and set its own padding |
| `protection.force-loaded-chunks` | `true` | Keep force-loaded chunks |
| `protection.players.last-logout` | `true` | Keep the chunks around where each player last logged out |
| `protection.players.respawn-points` | `true` | Keep the chunks around each player's respawn point |
| `protection.players.radius` | `2` | Chunks kept around each player point (2 means a 5x5 square) |
| `protection.abort-if-provider-fails` | `true` | Stop and delete nothing if a claim plugin, `zones.yml` or the player data can't be read |
| `protection.block-entities.enabled` | `false` | Keep chunks with chests, barrels and so on. Off by default because villages and dungeons have chests too |
| `scan.bossbar` | `true` | Show a progress bar to the player who started a scan |
| `reports.keep` | `10` | How many scan reports to keep |
| `reports.timezone` | server | Timezone for report names, like `Europe/Berlin` |
| `execution.restart-after-queue` | `false` | Restart the server right after a trim is queued |
| `schedule.enabled` | `false` | Queue a trim on a weekly schedule |

---

## Good to know

- **`InhabitedTime` isn't a build detector.** It counts how long players were nearby, not what they built. A base nobody visits much can have a low value. Use claims, `/dust protect` or padding for anything that matters, and always read the scan first.
- **Expect a ring of kept chunks** around places people went. Players raise `InhabitedTime` for chunks around them, not just the one they stand in.
- **Deleted chunks regenerate from the seed.** If you changed the world generator or updated Minecraft since they were made, the new terrain may not line up with the old.
- **If a claim plugin fails to load its claims, nothing gets deleted.** ChunkDust never treats an error as "nothing is protected". That includes a claim plugin that's installed but failed to start.
- **Removed a claim plugin but kept its folder?** ChunkDust sees the `plugins/<Plugin>` folder, says the plugin was found in the files but isn't running, and ignores it. Its claims aren't protected then. If you expected it to run, check the startup log: a jar that failed to load looks the same.
- **GriefDefender has to manage every scanned world.** If GriefDefender has no claim data for a world (for example because claims are turned off there), scans stop. Set `protection.providers.griefdefender.enabled: false` only if you protect those areas another way.
- **Lands, Towny, HuskClaims, Residence and PlotSquared can't be read yet.** If one of them is installed, scans stop with an error until you set `enabled: false` for it under `protection.providers`. Only do that if you protect those areas another way, for example with `/dust protect`.
- **Edited `zones.yml` by hand?** Run `/dust reload`. If the file has a mistake (including a zone listed twice, or an empty file), scans stop until it's fixed, so a typo never removes a zone's protection.
- **Zones follow their world by name** if the world's id changed, for example after restoring it without `uid.dat`, and the report says so. A zone whose world isn't loaded protects nothing until that world is loaded again, and scan reports warn about it.
- **Unreadable chunks are kept** unless you change `keep-unreadable-chunks`.
- **A queued trim that can't run stays queued.** If a world folder moved, a region folder holds files in another format, or the protection snapshot is missing, nothing is deleted and the console says why. `/dust status` shows it too. Fix it or run `/dust cancel`.
- **Crash or restart in the middle of a trim?** Every region is written to a journal before its files are touched. The next start finishes the regions that were cut off, then carries on. If a region couldn't be finished and players were in the world before the next start, chunks saved in the meantime are kept. If you cancel a trim that already started, the next start only finishes the regions it began, so their region, entity and POI files stay in sync.
- **A region ChunkDust can't rewrite safely is left alone**, for example one with a damaged header. The trim report lists it.

---

## Building from source

You need JDK 21 or newer.

```
./gradlew build
```

On Windows use `gradlew.bat build`. The jar ends up in `build/libs/`.

---

## Help and bug reports

Join the [Discord server](https://discord.gg/EDAdhD2W7Y) for help or to report a bug. Mention your server software and version, the ChunkDust version, your claim plugins and the relevant part of the console log. If a trim went wrong, include the report from `plugins/ChunkDust/reports/`.

---

## License

ChunkDust is released under the [MIT License](LICENSE).
