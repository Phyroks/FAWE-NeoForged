<!-- Modrinth description. Pictures load from GitHub (main branch); regenerate them with banners.py, push, then paste this file. -->
![FAWE NeoForged](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-fawe-neoforged.png)

**FastAsyncWorldEdit for NeoForge 1.21.1 servers: fast, asynchronous world editing that also handles modded blocks.**

FAWE NeoForged is an unofficial port of [FastAsyncWorldEdit](https://github.com/IntellectualSites/FastAsyncWorldEdit),
the fast version of WorldEdit known from Paper servers. You get the WorldEdit commands you know, and edits of millions
of blocks that finish in seconds while the server keeps running. It is installed on the server only; players join
with a plain client.

```
//set stone        4,200,000 blocks   ≈ 2 s
//undo             same edit back     ≈ 1.5 s
```

> ⚠️ **Unofficial port:** not affiliated with or supported by IntellectualSites or EngineHub. Please report problems
> on the [FAWE NeoForged issue tracker](https://github.com/Phyroks/FAWE-NeoForged/issues), not to the FAWE or WorldEdit
> developers.

📖 **Commands and usage:** [FastAsyncWorldEdit documentation](https://intellectualsites.gitbook.io/fastasyncworldedit)
and [WorldEdit documentation](https://worldedit.enginehub.org/en/latest/)

---

![Features](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-features.png)

- All WorldEdit commands: selections, `//set`, `//replace`, `//copy`, `//paste`, brushes, schematics and `//undo`
- FastAsyncWorldEdit's additions on top, such as its larger set of brushes, patterns and masks
- Server-side only: nothing to install for players
- No telemetry: no bStats and no automatic update checks

[![Performance](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-performance.png)](https://github.com/Phyroks/FAWE-NeoForged)

- Blocks are written straight into the chunk sections, the way FastAsyncWorldEdit does it on Paper
- Edits are processed off the main thread, so players can keep playing while a large edit runs
- Lighting is recalculated by the game's own light engine
- Example: `//set` on 4.2 million blocks takes about 2 seconds, `//replace` and `//undo` about 1.5 seconds

[![Modded blocks](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-modded-blocks.png)](https://github.com/Phyroks/FAWE-NeoForged)

- Every block of every mod can be selected, set, copied and pasted, including block states with properties the mods
  define themselves
- Works in large modpacks with more than 65,536 block states
- Block entities of mods (chests, machines, tanks …) are created and keep their data when copied and pasted
- Machines and cables get their usual callbacks when FAWE places or removes them, and neighbouring blocks are told about
  the change, so networks reconnect

[![Compatibility](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-compatibility.png)](https://github.com/Phyroks/FAWE-NeoForged)

Some blocks only behave correctly when they are placed exactly the way the game itself places them. For those there
are two switches:

- **For certain blocks or whole mods:** list them under `fawe-vanilla-path` in `config/worldedit/worldedit.properties`,
  as block ids or mod ids separated by commas, e.g. `fawe-vanilla-path=create,mekanism:basic_energy_cube`. These blocks
  are always placed through the game's own `setBlock`.
- **For yourself only:** `//perf neighbors on` gives every block you change the full vanilla behaviour, such as sand
  that falls and redstone that updates. Slower, but the most compatible.

[![Permissions](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-permissions.png)](https://modrinth.com/plugin/luckperms)

- Without a permissions mod, operators can use everything
- With [LuckPerms](https://modrinth.com/plugin/luckperms) installed, permissions come from LuckPerms: the usual
  `worldedit.*` and `fawe.*` nodes, including `fawe.bypass` for region and limit bypass
- `/wea` and FAWE's other permission toggles work as on Paper

---

![Installation](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-installation.png)

## 📦 Requirements

| | |
|---|---|
| **Server** | NeoForge **21.1.x** for Minecraft **1.21.1** |
| **Java** | **21** |
| **Players** | Nothing to install |
| **Optional** | [LuckPerms](https://modrinth.com/plugin/luckperms) for permissions |
| **Not together with** | WorldEdit (both use the mod id `worldedit`) |

## 🚀 Installation

1. Remove WorldEdit from the server if it is installed.
2. Put `FAWE-NeoForged-<version>.jar` into the `mods/` folder.
3. Start the server. The settings are created under `config/worldedit/`.

---

[![Credits & license](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-credits.png)](https://github.com/IntellectualSites/FastAsyncWorldEdit)

FAWE NeoForged is based on [FastAsyncWorldEdit](https://github.com/IntellectualSites/FastAsyncWorldEdit) by
IntellectualSites and [WorldEdit](https://github.com/EngineHub/WorldEdit) by EngineHub. Like both, it is licensed
under the **GPL-3.0**. The source code is on [GitHub](https://github.com/Phyroks/FAWE-NeoForged); the licenses of all
bundled libraries are inside the jar under `META-INF/licenses/`.

---

[![Support](https://raw.githubusercontent.com/Phyroks/FAWE-NeoForged/main/worldedit-neoforge/docs/modrinth/banner/banner-support.png)](https://github.com/Phyroks/FAWE-NeoForged/issues)

## ❓ Support

Found a bug or have an idea? Open an issue on [GitHub](https://github.com/Phyroks/FAWE-NeoForged/issues).
