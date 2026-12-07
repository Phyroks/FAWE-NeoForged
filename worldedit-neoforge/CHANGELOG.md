# 2.16.4-neoforge.7

- Fixed edits not showing up for players on servers with Moonrise: chunks beyond the simulation distance were not
  sent again, so pastes looked cut off (e.g. a train without tracks and interior from some point on) and `//undo`
  seemed to leave blocks behind, until rejoining.
- Fixed `//copy` failing with "Cannot read field "sectionStorage" because "level.entityManager" is null" on servers
  with Moonrise and Create, and pasting entities (e.g. super glue) on servers with Moonrise.

# 2.16.4-neoforge.6

- `//flip` (left/right) no longer loses the material of Create: Copycats+ slabs and half layers: they got the block
  state from before the flip and could not find the half their material was in.
- Flipping up or down (`//flip up`, `//flip down`) now also uses Create's logic for Create and Copycats+ blocks, so
  copycats keep their shape and their material per part.
- Create's super glue is copied, pasted, moved and saved in schematics together with its blocks, also without `-e`.
  Its glued box is now turned and flipped with the blocks instead of only being moved.
- Works on servers with Moonrise: edits failed there with "Error performing chunk call" because Moonrise replaces
  Minecraft's light engine. FAWE now notices Moonrise and has its Starlight engine fix the light.

# 2.16.4-neoforge.4

- `//flip` and `//rotate` now mirror and rotate blocks of other mods with the mod's own logic, e.g. Create: Copycats+
  vertical steps, slopes, bytes and stairs. Blocks that ignore it are transformed as before.
- With Create installed, block entities are transformed like in a turning contraption, so a copycat's material per
  part moves with its part.
- Flipping up or down still uses FAWE's own logic: Minecraft only mirrors horizontally.

# 2.16.4-neoforge.3

- Fixed commands that read existing blocks (`//stack`, `//copy`, `//replace`, `//undo` …) failing with
  "Cannot enter synchronized block because "detector" is null" on servers with performance mods that remove
  Minecraft's chunk locking (e.g. Lithium's `chunk.no_locking`).

# 2.16.4-neoforge.2

- Fixed an error on server start ("Failed to parse FaweVersion"): FAWE could not read its own version number, so
  `/fawe version` showed `NoVer-SNAPSHOT`. Editing was not affected.
- The links to the source code and the issue tracker point to the new repository
  [Phyroks/FAWE-NeoForged](https://github.com/Phyroks/FAWE-NeoForged).

# 2.16.4-neoforge.1

First release of FAWE NeoForged, an unofficial NeoForge port of FastAsyncWorldEdit. Not affiliated with or supported
by IntellectualSites.

- FastAsyncWorldEdit for NeoForge 1.21.1 servers (server-side only; players do not need it)
- About 10 to 20 times faster than WorldEdit for large edits (e.g. `//set` of 4.2 million blocks in about 2 seconds)
- Modded blocks: block states beyond 65,536 (large modpacks), block entities, `onPlace`/`onRemove`, capabilities and
  neighbour updates for machines and cables, block property types defined by mods
- `fawe-vanilla-path` in `worldedit.properties`: blocks or mods that always go through vanilla's `setBlock`
- `//perf neighbors on`: vanilla behaviour for every block you change (slower, most compatible)
- Permissions: operators can do everything; with LuckPerms installed, permissions come from LuckPerms
- Cannot be installed together with WorldEdit (same mod id `worldedit`)
