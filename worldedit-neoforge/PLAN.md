# FAWE für NeoForge 1.21.1 – Plan

Ziel: FAWE-Geschwindigkeit auf einem **NeoForge-1.21.1-Dedicated-Server**. Kein Client/Singleplayer.
Branch: `feature/neoforge-1.21.1`.

## Architektur

```
worldedit-core      (unverändert, FAWE-Core)
worldedit-neoforge
 ├─ platform/   ← aus WorldEdit 7.3.x (NeoForge 1.21.1) übernommen, an FAWE-Core angepasst
 ├─ fawe/       ← FaweNeoForge (IFawe), TaskManager, QueueHandler
 └─ adapter/    ← Port von worldedit-bukkit/adapters/adapter-1_21 (Mojmap 1.21.1),
                  Bukkit/Paper/Moonrise ersetzt durch Vanilla/NeoForge
```

Build: ModDevGradle, NeoForge 21.1.x, Java 21. Access Transformer statt Reflection, wo möglich.

## Phasen

| #  | Phase | Abnahme |
|----|-------|---------|
| 0  | Grundgerüst: Modul, ModDevGradle, leere Server-Mod | Dev-Server startet, Mod geladen |
| 1  | Plattform: WorldEdit-NeoForge-Code übernehmen, an FAWE-Core anpassen | `//wand`, `//pos1`, `//set stone` funktionieren (noch langsam) |
| 2  | FAWE-Anbindung: `IFawe`, TaskManager (Server-Tick), QueueHandler, Config | FAWE startet, Befehle laufen über FAWE-Queue |
| 3  | Schnelle Chunk-Pfade: GetBlocks, FaweAdapter, PlatformAdapter, Chunk-Pakete; Moonrise ersetzen | `//set` > 10 Mio. Blöcke asynchron ohne Lag-Spikes, `//undo` korrekt |
| 4  | Vollständigkeit: Block-Entities, Entities, Biome, Licht, Schematics, History | `//copy`/`//paste` mit Truhen und Entities, Licht korrekt |
| 4b | Mod-Kompatibilität: Callback-Pass (siehe unten) | Multiblocks/Capabilities anderer Mods reagieren auf FAWE-Edits |
| 5  | Härtung: Testpack mit populären Mods, Threading-Tests, Benchmark gegen WorldEdit | Messwerte, keine Crashes |
| 6  | Optional: `//regen`, Release-Build, CI | – |

## Phase 4b – Callback-Pass für andere Mods

Problem: FAWE schreibt direkt in Chunk-Sections und umgeht `setBlockState`. Andere Mods verlassen
sich aber meist auf diese Signale:
- `BlockState#onPlace` / `#onRemove` (z. B. Multiblock-Erkennung)
- Block-Entity-Lebenszyklus (`onLoad`, `setRemoved`)
- `Level#invalidateCapabilities(pos)` (Energie-/Item-Anschlüsse)
- Nachbar-Updates (`neighborChanged`)

Lösung (zweigeteilter Pfad):
1. Beim Start pro `Block`-Klasse einmal prüfen, ob sie `onPlace`/`onRemove` überschreibt oder eine
   Block-Entity hat → Flag „braucht Callbacks“ cachen.
2. Edit läuft komplett über den schnellen Chunk-Pfad.
3. Danach auf dem Main-Thread nur für markierte Positionen (alter **oder** neuer Zustand markiert)
   die Callbacks auslösen, gebündelt pro Chunk. Aufbauen auf FAWEs Side-Effect-System und
   `PaperweightPostProcessor`.

Zusätzlich:
- Config-Liste: Blöcke/Mods, die immer über den Vanilla-`setBlock`-Pfad gehen.
- Schalter pro Spieler (Korrektheit vor Tempo).
- Bei Bedarf gezielte Kompatibilität für einzelne Mods (z. B. Create).

Grenze: Mods mit Mixins direkt in `LevelChunk#setBlockState` werden so nicht erreicht → nur durch
Tests in Phase 5 auffindbar.

## Bekannte offene Punkte (aus der Umsetzung)

- **Eigene Property-Typen von Mods:** `NeoForgeTransmogrifier` fällt für Typen außer Boolean/Integer/
  Direction/Enum auf `IPropertyAdapter` zurück. FAWE castet aber fest auf `AbstractProperty`
  (`BlockState`, `BlockTypesCache`) → Absturz, sobald eine Mod so einen Typ nutzt. Lösung: auf eine
  `EnumProperty` über `nativeProperty.getName(value)` abbilden, Werte in beide Richtungen umwandeln.
- **Weltnamen:** `NeoForgeWorld#getName()` ist für alle Dimensionen gleich, FAWE legt die Disk-History
  nach Weltnamen ab → Overworld/Nether teilen sich den Ordner.
- **`setPermission`:** NeoForges PermissionAPI ist nur lesend → `/wea` (Region-Bypass) wirkungslos.
  Optional über LuckPerms-API lösen.
- **Phase 3 Stand:** `//set` 4,2 Mio. Blöcke in ~3,2 s (~1,3 Mio./s) in vorher ungeladenen Chunks, Server
  im Schnitt < 2 ms/Tick, einzelne Ticks bis ~50 ms. Noch nicht getestet: Chunk-Versand an verbundene
  Spieler, > 10 Mio. Blöcke, Biome-Änderungen, Entities. Die Undo-Meldung fehlte einmal im Log (Ursache offen).
- **Phase 4 Stand (Teil 1):**
  - Licht rechnet Vanillas Licht-Engine (`NeoForgeLighting`): Positionen mit geänderten Licht-Eigenschaften
    werden pro Chunk an die Engine übergeben, vorher werden die Himmelslicht-Quellen des Chunks neu berechnet.
    FAWEs `NMSRelighter` lieferte überall 14. Geprüft: geschlossener Kasten 0, darüber 15, Decke weg 15,
    Glowstone korrekt; 4,2 Mio. Blöcke in 2,5 s, längster Tick 16 ms.
  - Block-Entities: `NeoForgeBlockMaterial` meldet `EntityBlock`s als Tile, und alle Zustände lösen ihr Material
    beim Start auf (sonst liest FAWE kein NBT). Truhe/Schild überleben `//stack`, Copy/Paste und `//undo`.
  - Entities mit `-e` und `//setbiome` funktionieren, Schematic speichern/laden ebenfalls.
  - Offen: `//paste -o` nach `//schem load` setzte an (0,0,0) (Konsole?), Weltnamen pro Dimension.
- **LZ4:** Minecraft 1.21.1 liefert `org.lz4:lz4-java:1.8.0` (bekannte Sicherheitslücke, im neueren
  Fork behoben). Beide haben dieselben Klassen, zur Laufzeit gilt Minecrafts Version.

## Risiken

1. Andere Mods sehen FAWE-Änderungen nicht (→ Phase 4b).
2. Threading-Prüfungen in Vanilla/Mods bei Zugriffen außerhalb des Main-Threads.
3. Kein Starlight auf NeoForge → normale Licht-Engine, langsamer.
4. Aufwand: Wochen bis Phase 3, Monate bis stabil; Wartung bei jedem NeoForge-Update.
