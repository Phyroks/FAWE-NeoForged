package com.fastasyncworldedit.neoforge;

import com.fastasyncworldedit.core.FAWEPlatformAdapterImpl;
import com.fastasyncworldedit.core.Fawe;
import com.fastasyncworldedit.core.FaweCache;
import com.fastasyncworldedit.core.math.BitArrayUnstretched;
import com.fastasyncworldedit.core.math.IntPair;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.util.MathMan;
import com.fastasyncworldedit.core.util.ReflectionUtils;
import com.fastasyncworldedit.core.util.TaskManager;
import com.google.common.collect.MapMaker;
import com.sk89q.worldedit.internal.util.LogManagerCompat;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.biome.BiomeTypes;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import net.minecraft.core.Holder;
import net.minecraft.core.IdMap;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.util.ThreadingDetector;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.phys.AABB;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.StampedLock;
import java.util.function.IntFunction;

/**
 * NeoForge counterpart of FAWE's {@code PaperweightPlatformAdapter} + {@code NMSAdapter}: low-level helpers that read
 * and replace whole {@link LevelChunkSection}s. Based on the non-Paper (Spigot) code paths, which only rely on vanilla
 * Minecraft; private members are opened via the access transformer instead of reflection.
 */
public final class NeoForgePlatformAdapter implements FAWEPlatformAdapterImpl {

    private static final Logger LOGGER = LogManagerCompat.getLogger();

    /**
     * Per world (dimension id) chunk-send locks, replaces {@code FaweBukkitWorld#getWorldSendingChunksMap}.
     */
    private static final ConcurrentHashMap<String, ConcurrentHashMap<IntPair, ChunkSendLock>> SENDING_CHUNKS =
            new ConcurrentHashMap<>();

    @Override
    public void sendChunk(IChunkGet chunk, int mask, boolean lighting) {
        if (!(chunk instanceof NeoForgeGetBlocks getBlocks)) {
            throw new IllegalArgumentException("(IChunkGet) chunk not of type NeoForgeGetBlocks");
        }
        getBlocks.send();
    }

    static String worldKey(ServerLevel level) {
        return level.dimension().location().toString();
    }

    private static ConcurrentHashMap<IntPair, ChunkSendLock> sendingChunks(String worldKey) {
        return SENDING_CHUNKS.computeIfAbsent(worldKey, k -> new ConcurrentHashMap<>());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Chunk access
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Keeps chunks FAWE works on loaded (like Paper's UNLOAD_COOLDOWN ticket). Without it a chunk loaded just for an
     * edit may be unloaded before FAWE writes to it, and the write goes to a detached LevelChunk and is lost.
     * Level 33 (distance 0) = loaded, not ticking. Expires after 30 s; re-added on every access.
     */
    private static final TicketType<ChunkPos> FAWE_TICKET =
            TicketType.create("fawe", Comparator.comparingLong(ChunkPos::toLong), 20 * 30);

    private static void addTicket(ServerLevel serverLevel, int chunkX, int chunkZ) {
        serverLevel.getChunkSource().addRegionTicket(FAWE_TICKET, new ChunkPos(chunkX, chunkZ), 0, new ChunkPos(chunkX, chunkZ));
    }

    public static CompletableFuture<LevelChunk> ensureLoaded(ServerLevel serverLevel, int chunkX, int chunkZ) {
        ServerChunkCache chunkSource = serverLevel.getChunkSource();
        LevelChunk levelChunk = getChunkImmediately(serverLevel, chunkX, chunkZ);
        if (levelChunk != null) {
            return CompletableFuture.completedFuture(levelChunk);
        }
        // Off the main thread: let the chunk system load the chunk asynchronously. Both tasks run in order on the
        // server's main-thread executor (between ticks), the ticket first so the chunk stays loaded afterwards.
        chunkSource.mainThreadProcessor.execute(() -> addTicket(serverLevel, chunkX, chunkZ));
        return chunkSource.getChunkFuture(chunkX, chunkZ, ChunkStatus.FULL, true)
                .thenApply(result -> (LevelChunk) result.orElse(null));
    }

    @Nullable
    public static LevelChunk getChunkImmediately(ServerLevel serverLevel, int chunkX, int chunkZ) {
        if (Fawe.isMainThread()) {
            addTicket(serverLevel, chunkX, chunkZ);
            return serverLevel.getChunk(chunkX, chunkZ);
        }
        // getChunkNow only reads the visible chunk map and is safe off the main thread
        LevelChunk nmsChunk = serverLevel.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (nmsChunk != null) {
            serverLevel.getChunkSource().mainThreadProcessor.execute(() -> addTicket(serverLevel, chunkX, chunkZ));
        }
        return nmsChunk;
    }

    static List<Entity> getEntities(LevelChunk chunk) {
        ServerLevel level = (ServerLevel) chunk.getLevel();
        // Through the level's entity getter, not its entityManager: Moonrise replaces the entity manager with its
        // own entity lookup and leaves the field null
        ChunkPos pos = chunk.getPos();
        AABB box = new AABB(pos.getMinBlockX(), chunk.getMinBuildHeight(), pos.getMinBlockZ(),
                pos.getMaxBlockX() + 1, chunk.getMaxBuildHeight(), pos.getMaxBlockZ() + 1);
        List<Entity> entities = new ArrayList<>();
        level.getEntities().get(box, entity -> {
            // Only those standing in the chunk: the box also finds entities of neighbouring chunks reaching into
            // it, e.g. a long super glue
            if (SectionPos.blockToSectionCoord(entity.getBlockX()) == pos.x
                    && SectionPos.blockToSectionCoord(entity.getBlockZ()) == pos.z) {
                entities.add(entity);
            }
        });
        return entities;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Sending chunks
    // ---------------------------------------------------------------------------------------------------------------

    public static void sendChunk(IntPair pair, ServerLevel nmsWorld, int chunkX, int chunkZ) {
        ChunkHolder chunkHolder = nmsWorld.getChunkSource().chunkMap.getVisibleChunkIfPresent(ChunkPos.asLong(chunkX, chunkZ));
        if (chunkHolder == null) {
            return;
        }
        // Any loaded chunk, not only ticking ones, like on Paper: with Moonrise players get chunks beyond the
        // simulation distance that do not tick, and would otherwise keep the old blocks of such chunks
        LevelChunk levelChunk = nmsWorld.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (levelChunk == null) {
            return;
        }
        String worldKey = worldKey(nmsWorld);
        StampLockHolder lockHolder = new StampLockHolder();
        beginChunkPacketSend(worldKey, pair, lockHolder);
        if (lockHolder.chunkLock == null) {
            return;
        }
        ChunkPos chunkPos = new ChunkPos(chunkX, chunkZ);
        nmsWorld.getServer().execute(() -> {
            try {
                ClientboundLevelChunkWithLightPacket packet = new ClientboundLevelChunkWithLightPacket(
                        levelChunk,
                        nmsWorld.getChunkSource().getLightEngine(),
                        null,
                        null
                );
                for (ServerPlayer player : nmsWorld.getChunkSource().chunkMap.getPlayers(chunkPos, false)) {
                    player.connection.send(packet);
                }
            } finally {
                endChunkPacketSend(worldKey, pair, lockHolder);
            }
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Section locking (vanilla ThreadingDetector) - see DelegateSemaphore
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Locks of block containers without a {@link ThreadingDetector}: performance mods (e.g. Lithium's
     * {@code chunk.no_locking}) remove it, so vanilla does not lock them at all. FAWE's own threads still need one
     * shared lock per container. Weak keys compared by identity, so replaced containers drop out.
     */
    private static final Map<PalettedContainer<BlockState>, DelegateSemaphore> DETECTORLESS_LOCKS =
            new MapMaker().weakKeys().makeMap();

    static DelegateSemaphore applyLock(LevelChunkSection section) {
        synchronized (section) {
            PalettedContainer<BlockState> blocks = section.getStates();
            ThreadingDetector detector = blocks.threadingDetector;
            if (detector == null) {
                return DETECTORLESS_LOCKS.computeIfAbsent(blocks, container -> new DelegateSemaphore(1, null));
            }
            synchronized (detector) {
                Semaphore currentLock = detector.lock;
                if (currentLock instanceof DelegateSemaphore delegateSemaphore) {
                    return delegateSemaphore;
                }
                DelegateSemaphore newLock = new DelegateSemaphore(1, currentLock);
                detector.lock = newLock;
                return newLock;
            }
        }
    }

    static void clearCounts(LevelChunkSection section) {
        section.tickingFluidCount = 0;
        section.tickingBlockCount = 0;
    }

    /**
     * Atomically replace a chunk section, holding the chunk-send write lock so no packet is built from a half-written
     * chunk. Port of {@code NMSAdapter#setSectionAtomic}.
     */
    static boolean setSectionAtomic(
            String worldKey,
            IntPair pair,
            LevelChunkSection[] sections,
            @Nullable LevelChunkSection expected,
            LevelChunkSection value,
            int layer
    ) {
        if (layer < 0 || layer >= sections.length) {
            return false;
        }
        StampLockHolder holder = lockChunkWrite(worldKey, pair);
        try {
            return ReflectionUtils.compareAndSet(sections, expected, value, layer);
        } finally {
            unlockChunkWrite(worldKey, pair, holder);
        }
    }

    /**
     * Like {@link #setSectionAtomic}, for callers that already hold {@link #lockChunkWrite}.
     */
    static boolean setSectionLocked(
            LevelChunkSection[] sections,
            LevelChunkSection expected,
            LevelChunkSection value,
            int layer
    ) {
        return layer >= 0 && layer < sections.length && ReflectionUtils.compareAndSet(sections, expected, value, layer);
    }

    /**
     * Take the chunk-send write lock, so no chunk packet is built while sections are swapped. Callers that also hold a
     * section's {@link DelegateSemaphore} must take this lock <b>first</b>: the server thread builds chunk packets while
     * holding the send read lock and then waits for the section (deadlock otherwise).
     *
     * @return the lock to pass to {@link #unlockChunkWrite}, {@code null} on the main thread (no lock needed)
     */
    @Nullable
    static StampLockHolder lockChunkWrite(String worldKey, IntPair pair) {
        if (Fawe.isMainThread()) {
            return null;
        }
        StampLockHolder holder = new StampLockHolder();
        sendingChunks(worldKey).compute(pair, (k, lock) -> {
            if (lock == null) {
                lock = new ChunkSendLock();
            } else if (lock.writeWaiting) {
                throw new IllegalStateException("Attempting to write chunk section when write is already ongoing?!");
            }
            holder.stamp = lock.lock.tryWriteLock();
            holder.chunkLock = lock;
            lock.writeWaiting = true;
            return lock;
        });
        if (holder.stamp == 0) {
            holder.stamp = holder.chunkLock.lock.writeLock();
        }
        return holder;
    }

    static void unlockChunkWrite(String worldKey, IntPair pair, @Nullable StampLockHolder holder) {
        if (holder == null) {
            return;
        }
        sendingChunks(worldKey).computeIfPresent(pair, (k, lock) -> {
            if (lock != holder.chunkLock) {
                throw new IllegalStateException("SENDING_CHUNKS stored lock does not equal lock attempted to be unlocked?!");
            }
            lock.lock.unlockWrite(holder.stamp);
            lock.writeWaiting = false;
            return lock;
        });
    }

    private static void beginChunkPacketSend(String worldKey, IntPair pair, StampLockHolder stampedLock) {
        sendingChunks(worldKey).compute(pair, (k, lock) -> {
            if (lock == null) {
                lock = new ChunkSendLock();
            }
            // Allow twice-read-locking, so if the packets have been created but not sent, we can queue another read
            if (lock.writeWaiting || lock.lock.getReadLockCount() >= 1 || lock.lock.isWriteLocked()) {
                return lock;
            }
            stampedLock.stamp = lock.lock.readLock();
            stampedLock.chunkLock = lock;
            return lock;
        });
    }

    private static void endChunkPacketSend(String worldKey, IntPair pair, StampLockHolder lockHolder) {
        sendingChunks(worldKey).computeIfPresent(pair, (k, lock) -> {
            if (lock.lock != lockHolder.chunkLock.lock) {
                throw new IllegalStateException("SENDING_CHUNKS stored lock does not equal lock attempted to be unlocked?!");
            }
            lock.lock.unlockRead(lockHolder.stamp);
            return null;
        });
    }

    static final class StampLockHolder {
        long stamp;
        ChunkSendLock chunkLock = null;
    }

    static final class ChunkSendLock {
        final StampedLock lock = new StampedLock();
        boolean writeWaiting = false;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Section creation
    // ---------------------------------------------------------------------------------------------------------------

    public static LevelChunkSection newChunkSection(
            final int layer,
            @Nullable final IntFunction<int[]> get,
            int[] set,
            Registry<Biome> biomeRegistry,
            @Nullable PalettedContainer<Holder<Biome>> biomes
    ) {
        final int[] blockToPalette = FaweCache.INSTANCE.BLOCK_TO_PALETTE.get();
        final int[] paletteToBlock = FaweCache.INSTANCE.PALETTE_TO_BLOCK.get();
        final long[] blockStates = FaweCache.INSTANCE.BLOCK_STATES.get();
        final int[] blocksCopy = FaweCache.INSTANCE.SECTION_BLOCKS.get();
        try {
            int numPalette = createPalette(layer, blockToPalette, paletteToBlock, blocksCopy, get, set);

            int bitsPerEntry = MathMan.log2nlz(numPalette - 1);
            if (bitsPerEntry > 0 && bitsPerEntry < 5) {
                bitsPerEntry = 4;
            } else if (bitsPerEntry > 8) {
                bitsPerEntry = MathMan.log2nlz(Block.BLOCK_STATE_REGISTRY.size() - 1);
            }

            int bitsPerEntryNonZero = Math.max(bitsPerEntry, 1);
            final int blockBitArrayEnd = MathMan.longArrayLength(bitsPerEntryNonZero, 4096);

            if (numPalette == 1) {
                Arrays.fill(blockStates, 0, blockBitArrayEnd, 0);
            } else {
                final BitArrayUnstretched bitArray = new BitArrayUnstretched(bitsPerEntryNonZero, 4096, blockStates);
                bitArray.fromRaw(blocksCopy);
            }

            final long[] bits = Arrays.copyOfRange(blockStates, 0, blockBitArrayEnd);
            final BitStorage nmsBits = bitsPerEntry == 0
                    ? new ZeroBitStorage(4096)
                    : new SimpleBitStorage(bitsPerEntry, 4096, bits);

            List<BlockState> palette;
            if (bitsPerEntry < 9) {
                palette = new ArrayList<>(numPalette);
                for (int i = 0; i < numPalette; i++) {
                    int ordinal = paletteToBlock[i];
                    blockToPalette[ordinal] = Integer.MAX_VALUE;
                    BlockState state = NeoForgeBlockStateIds.toMinecraft(ordinal);
                    palette.add(state != null ? state : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                }
            } else {
                palette = List.of();
            }

            final PalettedContainer<BlockState> blockStatePalettedContainer = new PalettedContainer<>(
                    Block.BLOCK_STATE_REGISTRY,
                    PalettedContainer.Strategy.SECTION_STATES,
                    PalettedContainer.Strategy.SECTION_STATES.getConfiguration(Block.BLOCK_STATE_REGISTRY, bitsPerEntry),
                    nmsBits,
                    palette
            );
            if (biomes == null) {
                biomes = new PalettedContainer<>(
                        biomeRegistry.asHolderIdMap(),
                        biomeRegistry.getHolderOrThrow(Biomes.PLAINS),
                        PalettedContainer.Strategy.SECTION_BIOMES
                );
            }
            return new LevelChunkSection(blockStatePalettedContainer, biomes);
        } finally {
            Arrays.fill(blockToPalette, Integer.MAX_VALUE);
            Arrays.fill(paletteToBlock, Integer.MAX_VALUE);
            Arrays.fill(blockStates, 0);
            Arrays.fill(blocksCopy, 0);
        }
    }

    /**
     * Port of {@code NMSAdapter#createPalette}. {@code __RESERVED__} entries in {@code set} are filled from {@code get}
     * (the current chunk contents) and written back into {@code set}, which therefore must be a copy.
     */
    private static int createPalette(
            int layer,
            int[] blockToPalette,
            int[] paletteToBlock,
            int[] blocksCopy,
            @Nullable IntFunction<int[]> get,
            int[] set
    ) {
        int numPaletteEntries = 0;
        int[] getArr = null;
        for (int i = 0; i < 4096; i++) {
            int ordinal = set[i];
            if (ordinal == BlockTypesCache.ReservedIDs.__RESERVED__) {
                if (get != null) {
                    if (getArr == null) {
                        getArr = get.apply(layer);
                    }
                    ordinal = getArr[i];
                }
                ordinal = Math.max(ordinal, BlockTypesCache.ReservedIDs.AIR);
                set[i] = ordinal;
            }
            int palette = blockToPalette[ordinal];
            if (palette == Integer.MAX_VALUE) {
                blockToPalette[ordinal] = numPaletteEntries;
                paletteToBlock[numPaletteEntries] = ordinal;
                numPaletteEntries++;
            }
        }
        int bitsPerEntry = MathMan.log2nlz(numPaletteEntries - 1);
        // If bits per entry is over 8, the game uses the global palette.
        if (bitsPerEntry > 8) {
            int[] ibdToOrdinal = NeoForgeBlockStateIds.ibdToOrdinal();
            int[] ordinalToIbd = NeoForgeBlockStateIds.ordinalToIbd();
            System.arraycopy(ibdToOrdinal, 0, paletteToBlock, 0, ibdToOrdinal.length);
            System.arraycopy(ordinalToIbd, 0, blockToPalette, 0, ordinalToIbd.length);
        }
        for (int i = 0; i < 4096; i++) {
            blocksCopy[i] = blockToPalette[set[i]];
        }
        return numPaletteEntries;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Biomes
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Build a fresh biome container for a section. {@code null} entries become plains.
     */
    @Nullable
    public static PalettedContainer<Holder<Biome>> getBiomePalettedContainer(
            @Nullable BiomeType[] biomes,
            Registry<Biome> biomeRegistry
    ) {
        if (biomes == null) {
            return null;
        }
        IdMap<Holder<Biome>> holders = biomeRegistry.asHolderIdMap();
        PalettedContainer<Holder<Biome>> container = new PalettedContainer<>(
                holders,
                biomeRegistry.getHolderOrThrow(Biomes.PLAINS),
                PalettedContainer.Strategy.SECTION_BIOMES
        );
        int index = 0;
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++, index++) {
                    BiomeType biomeType = biomes[index];
                    if (biomeType == null) {
                        continue;
                    }
                    Holder<Biome> biome = adapt(biomeType, biomeRegistry);
                    if (biome != null) {
                        container.set(x, y, z, biome);
                    }
                }
            }
        }
        return container;
    }

    @Nullable
    static Holder<Biome> adapt(BiomeType biomeType, Registry<Biome> biomeRegistry) {
        return biomeRegistry
                .getHolder(ResourceKey.create(Registries.BIOME, ResourceLocation.parse(biomeType.id())))
                .orElse(null);
    }

    static BiomeType adapt(Holder<Biome> biome) {
        return biome.unwrapKey()
                .map(key -> BiomeTypes.get(key.location().toString()))
                .orElse(BiomeTypes.PLAINS);
    }

    static void setBiomesToChunkSection(LevelChunkSection section, PalettedContainer<Holder<Biome>> biomes) {
        section.biomes = biomes;
    }

}
