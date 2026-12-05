![FAWE NeoForged](worldedit-neoforge/docs/modrinth/banner/banner-fawe-neoforged.png)

# FAWE NeoForged

An unofficial port of [FastAsyncWorldEdit](https://github.com/IntellectualSites/FastAsyncWorldEdit) to **NeoForge
1.21.1**: fast, asynchronous world editing for NeoForge servers, including modded blocks. Server-side only.

> ⚠️ This port is **not affiliated with or supported by IntellectualSites or EngineHub**. Please report problems
> [here](https://github.com/Phyroks/FAWE-NeoForged/issues), not to the FAWE or WorldEdit developers.

## Download

- [Modrinth](https://modrinth.com/project/SrintY8u), with features, requirements and installation
- [GitHub releases](https://github.com/Phyroks/FAWE-NeoForged/releases)

FAWE NeoForged uses the mod id `worldedit` and cannot be installed together with WorldEdit.

## Building

Java 21 or newer is needed (the CI uses 25).

```sh
./gradlew :worldedit-neoforge:build
```

The mod is `worldedit-neoforge/build/libs/FAWE-NeoForged-<version>.jar`. `./gradlew :worldedit-neoforge:runServer`
starts a development server.

## Releasing

1. Add a section for the new version at the top of [`worldedit-neoforge/CHANGELOG.md`](worldedit-neoforge/CHANGELOG.md).
2. Push a tag `v<FAWE version>-neoforge.<n>`, e.g. `v2.16.4-neoforge.2`.

The [release workflow](.github/workflows/release-neoforge.yml) builds the jar and publishes it on Modrinth and as a
GitHub release. It needs the repository secret `MODRINTH_TOKEN`.

## Repository layout

- `worldedit-neoforge/`: the NeoForge platform; [`PLAN.md`](worldedit-neoforge/PLAN.md) describes the port and its
  test results
- `worldedit-core/`: FastAsyncWorldEdit's core, shared with the original
- `worldedit-neoforge/docs/modrinth/`: the Modrinth description and its banners (`banners.py`)

The other platforms of FastAsyncWorldEdit (Bukkit, Paper) are not built on this branch.

## Credits & license

Based on [FastAsyncWorldEdit](https://github.com/IntellectualSites/FastAsyncWorldEdit) by IntellectualSites and
[WorldEdit](https://github.com/EngineHub/WorldEdit) by EngineHub. Licensed under the [GPL-3.0](LICENSE.txt), like both.
