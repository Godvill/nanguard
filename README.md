# Nanguard

**Nanguard** is a safety net against broken mods: it blocks NaN / Infinity / overflow
values from corrupting entity health and absorption, and auto-resets stuck negative
absorption. Every block is logged with a filtered stack trace showing the likely
source mod.

Works on **Minecraft 1.20.1, Fabric**, client and server (`environment: "\*"`).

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
* **Diagnostics**: a throttled watch log for absorption changes with stack traces
marked `\[MOD?]` for foreign code, so the culprit is visible at a glance.

Nanguard is designed to be a **passive observer**: it does not touch honest damage
values, only garbage ones.

## Commands

|Command|Description|
|-|-|
|`/nanguard scan`|Scan loaded entities for garbage values (default)|
|`/nanguard fix`|Fix all found garbage values|
|`/nanguard fixme`|Fix values on yourself only|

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

