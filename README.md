# ChunkDust

A free Paper plugin that clears out the chunks nobody actually uses.

ChunkDust reads each chunk's `InhabitedTime` (how long players have been near it) straight from the region files. Chunks below a threshold you set, for example 5 minutes, get deleted and regenerate fresh if someone ever goes back. Anything protected by a claim plugin is never touched. Every trim starts with a dry-run preview and needs a confirm.

> **Status:** in development. There is no release yet, and commands or config may still change.

---

## Features

- Deletes unused chunks by `InhabitedTime`, from inside the server. No stopping the server by hand.
- Optional extra rules per world: how long ago a chunk was last visited, which Minecraft version last saved it, its generation status, distance from spawn and more.
- Keeps chunks with things worth keeping, like named or tamed mobs, villagers, item frames and armor stands (optional).
- Keeps claimed land safe: GriefDefender, GriefPrevention, WorldGuard, Lands, Towny, HuskClaims, Residence and PlotSquared.
- Built-in protections too: spawn radius, manual zones, force-loaded chunks, player logout and respawn points.
- Dry-run scans with a full report of what would be deleted and why each kept chunk was kept.
- Per-world settings (threshold, radius limits, on/off).
- Safe to restart or crash mid-trim: the next startup finishes the interrupted work, so region, entity and POI files never end up half-edited.
- Commands **and** an in-game menu.
- Cleans up `region`, `entities` and `poi` together, so no ghost mobs or old villager job sites show up after regen.

---

## How it works

1. **Scan.** `/dust scan` reads the region files without changing anything and tells you how many chunks would go.
2. **Queue.** `/dust run` takes a snapshot of every claim and protected area, shows a summary and asks you to confirm.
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
| `/dust protect here <name> [radiusChunks]` | Protect the area around you |
| `/dust protect area <name> <x1> <z1> <x2> <z2> [world]` | Protect a rectangle (block coordinates) |
| `/dust protect remove <name>` | Remove a protected zone |
| `/dust protect list` | List protected zones |
| `/dust providers` | Show which claim plugins were found and how many areas each protects |
| `/dust reload` | Reload the config and messages |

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
| `chunkdust.reload` | `/dust reload` |
| `chunkdust.notify` | Getting told when a scan finishes or a trim is queued, cancelled or done |

---

## The menu

`/dust` opens a menu with everything the commands can do:

- **Scan** and **Trim** walk you through it step by step: pick worlds, pick a threshold, look at the preview, confirm.
- **Check this chunk** shows the chunk you're in, its time and what protects it.
- **Protections**, **Providers**, **Settings** and **History** each have their own page.

Trims from the menu need a shift-click to confirm.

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
| `protection.default-padding` | `1` | Extra chunks kept around every protected area |
| `protection.providers.<plugin>` | on | Turn a claim plugin integration on or off, and set its padding |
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
- **If a claim plugin fails to load its claims, nothing gets deleted.** ChunkDust never treats an error as "nothing is protected".
- **Unreadable chunks are kept** unless you change `keep-unreadable-chunks`.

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
