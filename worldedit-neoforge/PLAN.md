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
| 6  | Optional: `//regen`, Release-Build, CI | Release-Jar läuft auf normalem NeoForge-Server |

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
- Config-Liste: Blöcke/Mods, die immer über den Vanilla-`setBlock`-Pfad gehen. (erledigt: `fawe-vanilla-path`)
- Schalter pro Spieler (Korrektheit vor Tempo). (erledigt: `//perf neighbors on`)
- Bei Bedarf gezielte Kompatibilität für einzelne Mods (z. B. Create).

Grenze: Mods mit Mixins direkt in `LevelChunk#setBlockState` werden so nicht erreicht → nur durch
Tests in Phase 5 auffindbar.

## Bekannte offene Punkte (aus der Umsetzung)

- **Eigene Property-Typen von Mods:** `NeoForgeTransmogrifier` fällt für Typen außer Boolean/Integer/
  Direction/Enum auf `IPropertyAdapter` zurück. FAWE castet aber fest auf `AbstractProperty`
  (`BlockState`, `BlockTypesCache`) → Absturz, sobald eine Mod so einen Typ nutzt. Lösung: auf eine
  `EnumProperty` über `nativeProperty.getName(value)` abbilden, Werte in beide Richtungen umwandeln.
  - **Erledigt:** Nachgestellt mit `fawe_devprobe:custom_properties` (eigener Typ mit Record-Werten und ein
    `Property<Integer>` mit Werten 0/5/10, das keine `IntegerProperty` ist): vorher startete FAWE gar nicht
    (`ClassCastException` in `BlockTypesCache`). Jetzt werden alle Typen außer Boolean/Integer/Direction als
    `EnumProperty` über `Property#getName` abgebildet und per `Property#getValue` zurückgewandelt (Enums inklusive,
    `getName` ist dort der Serialized Name). Geprüft: Start, alle Minecraft-Zustände zugeordnet, `//set` mit
    Properties, `//count`/`//replace` nach einzelnen Properties, Copy/Paste, Schematic, `//undo`.
- **Weltnamen:** `NeoForgeWorld#getName()` ist für alle Dimensionen gleich, FAWE legt die Disk-History
  nach Weltnamen ab → Overworld/Nether teilen sich den Ordner.
- **`setPermission`:** NeoForges PermissionAPI ist nur lesend → `/wea` (Region-Bypass) wirkungslos.
  Optional über LuckPerms-API lösen.
  - **Erledigt:** `NeoForgePermissionOverrides` hält gesetzte Rechte pro Spieler im Speicher bis zum Logout (wie ein
    Bukkit-Permission-Attachment) und hat Vorrang vor dem Provider; `fawe.bypass` vererbt wie in FAWEs plugin.yml an
    `fawe.bypass.regions` und `fawe.limit.unlimited`. Wirkt für `/wea` und `//tips`. Kein LuckPerms nötig.
    Geprüft mit `/faweprobe permtest` (FakePlayer, kein OP): vorher kein Bypass, nach `/wea` Bypass + unlimited,
    Edit setzt 16 Blöcke; nach erneutem `/wea` wird der Edit abgelehnt („No allowed region“); nach Logout zurückgesetzt.
  - **LuckPerms:** Ist die Mod `luckperms` installiert, prüft `LuckPermsPermissionsProvider` Rechte direkt über die
    LuckPerms-API (beliebige Strings inkl. Wildcards; NeoForges PermissionAPI kennt nur vorab registrierte Knoten).
    Nicht gesetzte Rechte fallen auf die Vanilla-Regel zurück (OP = alle), wie `default: op` auf Bukkit; ein
    explizites `false` sperrt auch OPs. `fawe.bypass` vererbt auch hier an seine Kinder. API nur `compileOnly`,
    nicht im Jar. Geprüft (LuckPerms-NeoForge 5.4.140, FakePlayer): ungesetzt+kein OP → false, User-Recht → true,
    `worldedit.*` → true, `fawe.bypass` → `fawe.bypass.regions`/`fawe.limit.unlimited` true, OP + `false` → false,
    Gruppenrecht → true, `/wea` weiter wirksam. Ohne LuckPerms startet und editiert der Release-Jar normal.
  - Hinweis: Region-Manager (WorldGuard, PlotSquared) existieren
    auf NeoForge nicht: Spieler ohne Bypass dürfen deshalb nirgends editieren, OPs haben den Bypass standardmäßig.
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
  - Weltnamen pro Dimension (`world_minecraft_the_nether`), getrennte History-Ordner.
  - `//paste -o` nach `//schem load` lag bei (0,0,0), wenn der Ursprung die kleinste Ecke war: Core-Fix in
    `FastSchematicReaderV3`.
- **Phase 4b Stand:** `NeoForgeBlockCallbacks`, abschaltbar mit `fawe-mod-callbacks=false` (worldedit.properties).
  - Mod-Blöcke (nicht `minecraft:`) mit eigenem `onPlace`/`onRemove` oder Block-Entity bekommen nach dem Edit auf dem
    Main-Thread `onRemove` (vor dem Laden der Tiles), danach `onPlace`, `invalidateCapabilities` und
    `updateNeighborsAt`. Fehlende Block-Entities werden für alle Blöcke sofort angelegt (Ticker + `onLoad`).
  - Vanilla-Blöcke bekommen bewusst keine Callbacks (Sand würde fallen, Wasser fließen, TNT zünden).
  - Test-Mod `fawe_devprobe` (Source-Set `devprobe`, nur Dev-Server): `/faweprobe` zeigt die Zähler.
    100 Maschinen: placed/loaded 100, removed 100 nach `//set stone`, Capability-Listener ausgelöst,
    nach `//undo` wieder da. 262.144 Maschinen: längster Tick ~15 ms. `//set stone` 4,2 Mio. weiter 2,3 s.
  - Nachbar-Updates: Mod-Blöcke, die auf Nachbarn reagieren (überschreiben `neighborChanged`/`updateShape`,
    `onPlace`/`onRemove` oder haben eine Block-Entity), bekommen neben geänderten Vanilla-Blöcken `neighborChanged` und
    ein Shape-Update, auch über Chunk-Grenzen. Vorab prüft die Palette jeder betroffenen Section und ihrer 6 Nachbarn
    (`maybeHas`), ob solche Blöcke vorkommen, sonst kostet es nichts. Geprüft: 10 Maschinen neben 10 neuen Steinen →
    10 Meldungen, +1 über die Chunk-Grenze, `//undo` gleich. Benchmark unverändert (`//set` erneut 1,29 s, `//undo` 1,41 s).
  - Liste „immer Vanilla-Pfad“: `fawe-vanilla-path=modid,modid:block` (worldedit.properties, gelesen beim ersten Edit).
    Diese Blöcke werden schnell geschrieben, dann auf dem Main-Thread kurz auf den alten Zustand zurückgesetzt und über
    `Level#setBlock` gesetzt → erreicht auch Mixins in `LevelChunk#setBlockState`. Geprüft: 25 Maschinen placed/loaded 25.
  - Schalter pro Spieler: `//perf neighbors on` schickt alle geänderten Blöcke der Session über denselben Vanilla-Pfad
    (Korrektheit vor Tempo, Main-Thread-Last wie bei WorldEdit). Geprüft: Sand fällt mit, schwebt ohne.
    Core-Fix dafür: `EditSessionBuilder` hängt `getPlatformPlacementProcessor` nur an, wenn er nicht `null` ist.
  - Stresstest (4 Threads) sauber, mit und ohne Vanilla-Liste.
- **Phase 5 – Grenze von 65.536 Blockzuständen:** FAWE speichert Zustände als `char` (Chunks, Clipboard, History).
  Testpack (Create, Mekanism, AE2, IE): 81.521 Zustände. Ordinals > 65.535 wurden still als anderer Block
  geschrieben (`ae2:fluix_block` → End Stone Brick Stairs). Weg B (umgesetzt): `NeoForgeBlockRegistry#values` meldet
  FAWE nur Blöcke bis 65.520 Zustände (Registry-Reihenfolge, Vanilla zuerst); ausgeschlossene Blöcke sind unbekannt
  (Parser-Fehler), Chunks mit ihnen werden nicht bearbeitet (Fehler im Log, Spieler sieht nur weniger geänderte
  Blöcke). Testpack: 164 Blöcke (16.001 Zustände), v. a. Create-Deko-Treppen/-Mauern.
- **Weg A (umgesetzt, ersetzt Weg B):** Ordinals sind im Core und im NeoForge-Modul `int` (Chunk-Sections, Filter,
  Masken, Clipboards, Schematic-Reader/-Writer, SIMD auf `IntVector`). Lichtwerte bleiben `char`. Alle 81.522
  Zustände des Testpacks sind registriert, das Budget ist entfernt.
  - Das Bukkit-Modul und seine 9 Adapter werden auf diesem Branch nicht mehr gebaut (nicht portiert).
  - `DiskOptimizedClipboard` Version 3: 4 Bytes pro Block (Version 1/2 lesbar). Max. Volumen ~536 Mio. Blöcke.
  - `MemoryOptimizedClipboard`: 4 statt 2 Bytes pro Block vor der Kompression (schnitt Ordinals > 65.535 still ab).
  - Schematic-Writer V2/V3: Paletten-Indizes `int`, V3 schrieb Varints mit max. 14 Bit.
  - Speicher: Chunk-Sections in FAWE-Queues 16 statt 8 KB. History speichert interne IDs als Varints, unverändert.
  - Geprüft: Core-Tests (185) grün; Create-/AE2-Blöcke mit Ordinals > 65.535 über `//set`, Vanilla-`setblock` +
    `//copy`/`//paste`, `//schem save`/`load`, `//undo`; Zählung exakt. Benchmark unverändert (`//set` 2,0 s,
    `//paste` 3,2 s), Stresstest 8×25 ohne Fehler.
- **Phase 5 – Benchmark** (Dev-Server, gleiches Testpack, flache Welt, Konsole, 256×64×256 = 4,2 Mio. Blöcke,
  gleiche Koordinaten; WorldEdit 7.3.8 per `runWeServer` in `run-we/`, FAWE per `runServer`):

  | Befehl | WorldEdit | FAWE |
  |---|---|---|
  | `//set stone` (Chunks ungeladen) | 38,9 s | 2,8 s |
  | `//set dirt` | 11,4 s | 1,3 s |
  | `//replace dirt stone` | 12,1 s | 1,3 s |
  | `//copy` | 0,4 s | 0,2 s |
  | `//paste` | 67,0 s | 3,1 s |
  | `//undo` (Paste) | 15,0 s | 1,3 s |

  WorldEdit blockiert dabei den Server-Thread komplett (in `tick query` unsichtbar, Konsolenbefehle zählen nicht
  zur Tick-Zeit). FAWE: Server tickt weiter, P99 ≤ 26 ms. Ein Durchlauf je Seite, keine Wiederholungen.
- **Phase 5 – Threading-Test** (`/faweprobe stress <threads> <rounds>`, Dev-Mod): N Threads bearbeiten über die API
  überlappende Bereiche in denselben 16 Chunks, der Server-Thread setzt gleichzeitig pro Tick 64 Maschinen/Glas/Luft;
  danach füllt ein Edit alles mit Maschinen, geprüft werden Block und Block-Entity jeder Position.
  - Gefunden: Deadlock Chunk-Paket ↔ Section-Schreiben (Watchdog-Absturz nach 60 s), Lock-Reihenfolge korrigiert.
  - Gefunden: Blöcke, die über sich selbst gesetzt werden (Maschine über Maschine, Truhe über Truhe), verloren ihre
    Block-Entity. Behoben.
  - Danach: 8×25, 16×25 und 4×200 Edits (bis 9,8 Mio. geänderte Blöcke), 0 Fehler, 0 falsche Blöcke, 0 fehlende
    Block-Entities, keine Threading-Fehler im Log.
- **Phase 5 – Blöcke mit vielen Properties** (`immersiveengineering:blueprint_shelf`, 9 Booleans + facing) ließen
  den Start abstürzen: Core nutzt jetzt bei Überlauf eine kompakte Property-Kodierung, andere IDs unverändert.
- **Phase 6 – Release-Build:** `./gradlew :worldedit-neoforge:releaseJar` (auch Teil von `build`) erzeugt
  `build/libs/FAWE-NeoForged-<version>.jar` (~26 MB): Mod-Code, zusammengeführter Core, reine
  Java-Bibliotheken relocated nach `com.fastasyncworldedit.libs`; `sqlite-jdbc` und `zstd-jni` (JNI, nicht
  relocatable) als NeoForge-Jar-in-Jar. Geprüft auf einem echten NeoForge-21.1.268-Server (Installer, Java 21) mit
  dem Testpack: Start, 81.521 Zustände, `//set` mit Ordinals > 65.535, `//copy`/`//paste`, `//schem save`/`load`,
  `//undo`, History-DB (SQLite), History-Kompression 9 (zstd), `//regen` (funktioniert bereits).
  - CI: `.github/workflows/build-neoforge.yml` baut `feature/neoforge-*` auf dem Fork und lädt das Jar hoch.
  - Veröffentlichung als inoffizieller Port „FAWE NeoForged“ (Name, Beschreibung, Autoren, Issue-Link in
    `neoforge.mods.toml`). Lizenzen im Jar: FAWEs `LICENSE.txt`/`NOTICE.txt` (GPL-3.0) in `META-INF/`, die der
    Bibliotheken in `META-INF/licenses/` (aus ihren Jars bzw. `src/release/licenses/`, Übersicht `THIRD-PARTY.txt`).
    Dafür baut `releaseShadowJar` ohne Lizenzdateien, `releaseJar` fügt sie danach an festen Orten hinzu.
- **LZ4:** Minecraft 1.21.1 liefert `org.lz4:lz4-java:1.8.0` (bekannte Sicherheitslücke, im neueren
  Fork behoben). Beide haben dieselben Klassen, zur Laufzeit gilt Minecrafts Version.

## Risiken

1. Andere Mods sehen FAWE-Änderungen nicht (→ Phase 4b).
2. Threading-Prüfungen in Vanilla/Mods bei Zugriffen außerhalb des Main-Threads.
3. Kein Starlight auf NeoForge → normale Licht-Engine, langsamer.
4. Aufwand: Wochen bis Phase 3, Monate bis stabil; Wartung bei jedem NeoForge-Update.
