# Allinone (Fabric, Minecraft 26.2)

Homes, warps, teleport requests, ranks, rank-prefixed chat, and moderation.

## Setup
1. Get the official template for 26.2 (https://fabricmc.net/develop/template or the
   `26.2` branch of FabricMC/fabric-example-mod) and copy only `gradlew`, `gradlew.bat` and the `gradle/` folder
   from it into this project (they hold the Gradle wrapper). Or, if Gradle is installed, run `gradle wrapper` here.
2. This project already has `build.gradle`, `settings.gradle` and `gradle.properties` (Loom, Fabric API and SQLite included).
   Check the versions in `gradle.properties` against https://fabricmc.net/develop and bump them if newer ones exist.
3. Needs Java 25. Run `./gradlew build`; the jar is in `build/libs/` (use the one without `-sources`).
4. Put the jar (plus Fabric API) in your server's `mods/` folder.

## First admin
By default, vanilla operators have every plugin permission (`"operatorsAreAdmins": true` in `config.json`).
Set it to `false` if you want ops to be ordinary players in this mod; then grant a rank from the console:

    rank set <playername> admin

The target may be offline. You cannot change your own rank or mute/warn/ban yourself.

## Web setup editor (no open ports)
1. Run `allinone editor` in the console or in game. The code (`aio1....`) is saved to
   `config/allinone/editor-code.txt`; in game a short click-to-copy line is shown (very long codes stay in the file).
2. Open the bundled `editor/index.html`, paste the code, and edit ranks as well as settings (homes and teleports,
   server tag, commands, language) in a friendly form. No hosted URL is configured by default; set
   `editorUrl` in `config.json` only if you trust that site with your layout and settings.
3. Copy the import command from the page and run it on the server, or save it in `editor-import.txt` and run
   `allinone import`. The old `ranks.json` and `config.json` are kept as `.bak` files first.

The code contains the whole rank config and `config.json`, compressed, so nothing is uploaded anywhere by this mod.
Older rank-only codes from previous versions still import (they just leave the settings alone).
Very long codes: put them in `config/allinone/editor-import.txt` and run `allinone import` with no argument.
Needs the permission `allinone.editor` (the console always has it).

## Commands
| Command | Permission node |
|---|---|
| /sethome [name] | home.set |
| /home [name] | home.use |
| /delhome <name> | home.delete |
| /homes | home.list |
| /homes <player> | home.others |
| /streamer [on\|off] | (anyone) |
| /home <name> <player> | home.others.tp |
| /banip <player\|ip> <duration or perm> [reason], /unbanip <ip> | mod.banip |
| /warp <name>, /warps | warp |
| /setwarp <name>, /delwarp <name> | warp.manage |
| /tpa, /tpahere <player>, /tpaccept, /tpadeny | tpa |
| /back (last location or death point) | back |
| /mute <player> [duration] [reason], /unmute <name> | mod.mute |
| /warn <player> <reason>, /warnings <player> | mod.warn |
| /tempban <player> <duration or perm> [reason], /untempban <name> | mod.tempban |
| /rank list, /rank info [player] | (anyone) |
| /rank set <player> <rank> | rank.manage |
| /allinone reload | allinone.reload |
| /allinone editor, /allinone import [code] | allinone.editor |

Durations: `30m`, `2h`, `1d`, `1w`, `1h30m`, or `perm`.
Player names in moderation, rank and other-player home commands may start with `@` and may be a UUID. They work
for offline players too, as long as the player has joined since this version was installed (or is in Mojang's
profile cache). New moderators get `home.others` and `home.others.tp` by default; existing `ranks.json` files
are not changed. The legacy `home` node still grants `/sethome`, `/home`, `/delhome` and `/homes`.

Other nodes: `home.unlimited`, `tp.bypass` (skips cooldown), `mod.exempt` (can't be muted/warned/banned by staff).
Permissions starting with `-` are explicit denials and override grants, including inherited ones.

## Files (in `config/allinone/`)
- `config.json`: `tpaTimeoutSeconds`, `teleportCooldownSeconds`, `maxTpaRequests`, `operatorsAreAdmins`,
  editor URL, `locale`, `disabledCommands` and `branding` (see below)
- `locales/en.json`: every message the mod sends (see "Messages and white-labeling")
- `ranks.json`: rank definitions (prefix, color, maxHomes = home limit per rank, inherits, permissions).
  Permissions support `*` and `mod.*` style wildcards. Run `/allinone reload` after editing.
- `data.db`: SQLite database with player ranks, homes, warps, mutes, bans and warnings.
  Schema version is tracked with `PRAGMA user_version`, so future updates can migrate it in place.
  Back it up by copying `data.db`, `data.db-wal` and `data.db-shm` (or stop the server first).

## Messages and white-labeling

Every message the mod shows lives in `config/allinone/locales/<locale>.json`. A copy of
`en.json` is created on first start; edit it freely and run `/allinone reload`.

- `{placeholders}` such as `{player}`, `{name}`, `{reason}` are filled in by the mod. Keep them in your text.
  `{server}` is always your branding name.
- `&a`, `&c`, `&l`, `&r`... color the message text (`&r` resets). Values that are filled in
  (player names, reasons) are never parsed for codes.
- To add a language, copy `en.json` to `de.json`, translate the values, and set `"locale": "de"` in `config.json`.
  Keys missing from your file are added from the English defaults automatically.

White-labeling is in `config.json`:

    "branding": {
      "enabled": true,
      "name": "My Server",
      "format": "[{name}]",
      "color": "gold"
    }

Every command reply and notice (homes, warps, tpa, moderation, ranks) starts with that prefix, for example
`[My Server] Home 'base' set.` Set `enabled` to `false` to remove the prefix, and use `{server}` inside
locale messages wherever you want the name. `format` accepts `&` codes (for example `&8[&bMy Server&8]`);
without codes the whole prefix uses `color`. The rank tag in chat uses the locale key `chat.rank_format`
(default `[{prefix}] `). Player chat is not branded, only this mod's own output.

## Updating

When you replace the jar with a newer version, new settings are added to `config.json` and `ranks.json` on the
next start (or `/allinone reload`) with their default values, and new messages are added to your locale file.
Your existing values are never changed. Before a file is rewritten, the old one is kept as `config.json.bak` /
`ranks.json.bak`. A file with a syntax error is left alone (a copy is saved as `.broken`) so you can fix it.
New permission nodes are not added to existing ranks; grant them yourself.

## Streamer mode

`/streamer` toggles it (`/streamer on`, `/streamer off`); it is remembered per player. `/homes` and `/homes <player>`
list each home with its coordinates and dimension; the viewer's or the home owner's streamer mode hides them as
`***`. The mask text is `streamer.mask` in the locale file.

This is server-side only: it cannot hide coordinates in the F3 debug screen, `/locate`, or vanilla death
messages, and it does not hide them from other mods running on the server. Use a client-side mod or a
vanilla-compatible privacy setup for those.

## Disabling commands

List command names (no slash) in `config.json`:

    "disabledCommands": ["tpa", "tpahere", "warn", "back"]

Disabled commands vanish from tab-complete and can't be run by anyone, including the console.
Disabling `tpa` also disables `tpaccept` and `tpadeny`; disabling `streamer` immediately unmasks
players' output. Run `/allinone reload` to apply changes without a restart. Names are the ones in the
command table, plus `banip` and `unbanip`. Unknown names are logged as warnings. `allinone` can't be
disabled, so you can always reload and edit ranks.

If a file has a syntax error, the `.broken` copy is kept and the last working settings stay in effect;
`/allinone reload` tells you which files were not applied. A newer `data.db` from a downgrade is renamed
`data.db.newer-<version>` so the server can still start.

## Notes
- Chat is handled by vanilla and the rank prefix is a scoreboard team prefix, so signed chat, chat
  reporting, client block lists and Discord bridges keep working. Mutes block messages at the chat event.
- Version-sensitive Minecraft calls are all in `Compat.java`.
- Data is cached in memory; database writes are synchronous and WAL is checkpointed on shutdown, so a
  hard crash cannot lose recent writes. Some durability comes at the cost of a small write latency.
- Homes/warps use stable dimension IDs (`minecraft:overworld`); the old `ResourceKey[...]` strings are
  still understood.
- `/back` survives restarts, refuses unsafe landings, and dismounts riders/passengers before teleporting.
