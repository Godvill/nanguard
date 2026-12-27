# Nanguard

**Nanguard** is a safety net against broken mods: it blocks NaN / Infinity / overflow
values from corrupting entity health and absorption, and auto-resets stuck negative
absorption. Every block is logged with a filtered stack trace showing the likely
source mod.

It also watches for **anomalous health/absorption jumps** — a burst of unearned
stats is logged to the server log with the culprit's stack, so a misbehaving mod
shows up by name.

Works on **Minecraft 1.20.1, Fabric**, client and server (`environment: "*"`).

## What it does

* **Health and absorption writes** are validated: NaN, Infinity and values beyond
the limit (1,000,000) are replaced with a safe value instead of corrupting the
entity.
* **Damage pipeline stages** (armor, magic, absorption) are guarded against float
overflow — e.g. `3.7e37` armor values.
* **Stuck negative absorption** is auto-reset on entity tick and on entity load.
* **On-load cleaning**: garbage in absorption and attributes is fixed when an
entity is loaded from the save; broken health is logged but never silently
changed — use the commands below to decide.
* **Watch mode**: logs anomalous jumps of health and absorption with a filtered
stack trace marked `[MOD?]` for foreign code. Normal gameplay produces no log
output — spawn-time stat setup, NBT chunk loading and regeneration are filtered
out. Thresholds are **relative** (a fraction of the entity's max health), so they
work the same on vanilla 20 HP mobs and on modpacks with thousands-of-HP bosses.

Nanguard is designed to be a **passive observer**: it does not touch honest damage
values, only garbage ones.

## Commands

|Command|Description|
|-|-|
|`/nanguard`|Scan loaded entities for garbage values (dry run)|
|`/nanguard scan`|Same as above|
|`/nanguard fix`|Scan and apply fixes (kill broken entities, clean attributes)|
|`/nanguard fixme`|Fix values on yourself only|
|`/nanguard watch`|Show the active watch configuration|
|`/nanguard reload`|Re-read the config file without restarting|

## Configuration

`config/nanguard-watch.json` is created on first launch with defaults. Edit it
and run `/nanguard reload` in game to apply — the mod never writes the file back.
Corrupt or missing values fall back to defaults automatically, and the effective
config is printed to the log at startup.

Key options:

* `healthRelJump` / `absorptionRelJump` — anomaly threshold as a fraction of
max health (default `0.5`)
* `healthMinAbsJump` / `absorptionMinAbsJump` — minimum absolute jump, filters
small-scale healing noise (defaults `5.0` / `4.0`)
* `driftWindowTicks` — max interval between growth steps counted as one burst
* `spawnGraceTicks` — quiet period after an entity spawns, mods that assign
stats at spawn are not flagged
* `logCooldownTicks` — per-entity cooldown between anomaly warnings
* `trustedPackages` — mods whose jumps are never logged (safety valve)

## Installation

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1+ for Minecraft 1.20.1.
2. Install [Fabric API](https://modrinth.com/mod/fabric-api).
3. Drop `nanguard-<version>.jar` into the `mods` folder.

## Building from source

```
./gradlew build
```

The jar is placed into `build/libs/`.

## License

This project is licensed under the [MIT License](LICENSE).

