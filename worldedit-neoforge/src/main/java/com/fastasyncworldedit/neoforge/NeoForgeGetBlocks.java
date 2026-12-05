package com.fastasyncworldedit.neoforge;

import com.fastasyncworldedit.core.Fawe;
import com.fastasyncworldedit.core.FaweCache;
import com.fastasyncworldedit.core.configuration.Settings;
import com.fastasyncworldedit.core.extent.processor.heightmap.HeightMapType;
import com.fastasyncworldedit.core.internal.exception.FaweException;
import com.fastasyncworldedit.core.math.BitArrayUnstretched;
import com.fastasyncworldedit.core.math.IntPair;
import com.fastasyncworldedit.core.nbt.FaweCompoundTag;
import com.fastasyncworldedit.core.queue.IChunk;
import com.fastasyncworldedit.core.queue.IChunkGet;
import com.fastasyncworldedit.core.queue.IChunkSet;
import com.fastasyncworldedit.core.queue.IQueueExtent;
import com.fastasyncworldedit.core.queue.implementation.QueueHandler;
import com.fastasyncworldedit.core.queue.implementation.blocks.CharGetBlocks;
import com.fastasyncworldedit.core.util.MathMan;
import com.fastasyncworldedit.core.util.MemUtil;
import com.fastasyncworldedit.core.util.NbtUtils;
import com.fastasyncworldedit.core.util.TaskManager;
import com.fastasyncworldedit.core.util.collection.AdaptedMap;
import com.fastasyncworldedit.core.util.task.FaweThreadUtil;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.internal.Constants;
import com.sk89q.worldedit.internal.util.LogManagerCompat;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.neoforge.internal.NBTConverter;
import com.sk89q.worldedit.neoforge.internal.NeoForgeEntity;
import com.sk89q.worldedit.util.SideEffect;
import com.sk89q.worldedit.util.formatting.text.TextComponent;
import com.sk89q.worldedit.world.biome.BiomeType;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.BitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.GlobalPalette;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.apache.logging.log4j.Logger;
import org.enginehub.linbus.tree.LinCompoundTag;
import org.enginehub.linbus.tree.LinDoubleTag;
import org.enginehub.linbus.tree.LinFloatTag;
import org.enginehub.linbus.tree.LinListTag;
import org.enginehub.linbus.tree.LinStringTag;
import org.enginehub.linbus.tree.LinTagType;

import javax.annotation.Nullable;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

/**
 * FAWE's chunk GET for NeoForge: reads Minecraft chunk sections into FAWE's {@code char[]} format and writes edits
 * back by replacing whole sections. Port of {@code AbstractBukkitGetBlocks} + {@code PaperweightGetBlocks} (non-Paper
 * paths), without Bukkit events (beacons) and with vanilla entity handling.
 */
public class NeoForgeGetBlocks extends CharGetBlocks {

    private static final Logger LOGGER = LogManagerCompat.getLogger();

    private static final Function<BlockPos, BlockVector3> POS_NMS_TO_WE = v -> BlockVector3.at(v.getX(), v.getY(), v.getZ());

    // --- from AbstractBukkitGetBlocks
    protected final ServerLevel serverLevel;
    protected final int chunkX;
    protected final int chunkZ;
    protected final ReentrantLock callLock = new ReentrantLock();
    protected final ConcurrentHashMap<Integer, IChunkGet> copies = new ConcurrentHashMap<>();
    protected final IntPair chunkPos;
    protected final int minHeight;
    protected final int maxHeight;
    protected boolean createCopy = false;
    protected boolean forceLoadSections = true;
    protected int copyKey = 0;

    // --- from PaperweightGetBlocks
    private final ReadWriteLock sectionLock = new ReentrantReadWriteLock();
    private final Registry<Biome> biomeRegistry;
    private final Object sendLock = new Object();
    private final String worldKey;
    private LevelChunk levelChunk;
    private LevelChunkSection[] sections;
    private DataLayer[] blockLight;
    private DataLayer[] skyLight;
    private boolean lightUpdate = false;

    public NeoForgeGetBlocks(ServerLevel serverLevel, int chunkX, int chunkZ) {
        super(serverLevel.getMinBuildHeight() >> 4, (serverLevel.getMaxBuildHeight() - 1) >> 4);
        this.serverLevel = serverLevel;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.minHeight = serverLevel.getMinBuildHeight();
        this.maxHeight = serverLevel.getMaxBuildHeight() - 1; // Minecraft max limit is exclusive
        this.chunkPos = new IntPair(chunkX, chunkZ);
        this.skyLight = new DataLayer[getSectionCount()];
        this.blockLight = new DataLayer[getSectionCount()];
        this.biomeRegistry = serverLevel.registryAccess().registryOrThrow(Registries.BIOME);
        this.worldKey = NeoForgePlatformAdapter.worldKey(serverLevel);
    }

    // =================================================================================================================
    // AbstractBukkitGetBlocks
    // =================================================================================================================

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public synchronized <T extends Future<T>> T call(IQueueExtent<? extends IChunk> owner, IChunkSet set, Runnable finalizer) {
        if (!callLock.isHeldByCurrentThread()) {
            throw new IllegalStateException("Attempted to call chunk GET but chunk was not call-locked.");
        }
        forceLoadSections = false;
        final ServerLevel nmsWorld = serverLevel;
        CompletableFuture<LevelChunk> nmsChunkFuture = ensureLoaded(nmsWorld);
        LevelChunk chunk = nmsChunkFuture.getNow(null);
        if ((chunk == null && MemUtil.shouldBeginSlow()) || Settings.settings().QUEUE.ASYNC_CHUNK_LOAD_WRITE) {
            try {
                // "Artificially" slow FAWE down if memory low as performing the operation async can cause large amounts
                // of memory usage
                chunk = nmsChunkFuture.get();
            } catch (InterruptedException | ExecutionException e) {
                LOGGER.error("Could not get chunk at {},{} whilst low memory", chunkX, chunkZ, e);
                throw new FaweException(
                        TextComponent.of("Could not get chunk at " + chunkX + "," + chunkZ + " whilst low memory: " + e.getMessage()));
            }
        }
        final int finalCopyKey = copyKey;
        if (chunk != null) {
            return tryInternalCall(set, finalizer, finalCopyKey, chunk, nmsWorld);
        }
        // Submit via the STQE as that will help handle excessive queuing by waiting for the submission count to fall
        // below the target size
        final Extent extent = FaweThreadUtil.getCurrentExtent();
        nmsChunkFuture.thenApply(nmsChunk -> owner.submitTaskUnchecked(() -> (T) tryWrappedInternalCall(
                set,
                finalizer,
                finalCopyKey,
                nmsChunk,
                nmsWorld,
                extent
        )));
        // Return a completed future to prevent deadlocks; the re-submitted task is tracked by the STQE.
        return (T) (Future) CompletableFuture.completedFuture(null);
    }

    private <T extends Future<T>> T tryWrappedInternalCall(
            IChunkSet set,
            Runnable finalizer,
            int copyKey,
            LevelChunk nmsChunk,
            ServerLevel nmsWorld,
            Extent extent
    ) {
        FaweThreadUtil.setCurrentExtent(extent);
        try {
            return tryInternalCall(set, finalizer, copyKey, nmsChunk, nmsWorld);
        } finally {
            FaweThreadUtil.clearCurrentExtent();
        }
    }

    private <T extends Future<T>> T tryInternalCall(
            IChunkSet set,
            Runnable finalizer,
            int copyKey,
            LevelChunk nmsChunk,
            ServerLevel nmsWorld
    ) {
        try {
            return internalCall(set, finalizer, copyKey, nmsChunk, nmsWorld);
        } catch (Throwable e) {
            LOGGER.error("Error performing chunk call at chunk {},{}", chunkX, chunkZ, e);
            return null;
        } finally {
            forceLoadSections = true;
        }
    }

    @Override
    public int getX() {
        return chunkX;
    }

    @Override
    public int getZ() {
        return chunkZ;
    }

    @Override
    public boolean isCreateCopy() {
        return createCopy;
    }

    @Override
    public int setCreateCopy(boolean createCopy) {
        if (!callLock.isHeldByCurrentThread()) {
            throw new IllegalStateException("Attempting to set if chunk GET should create copy, but it is not call-locked.");
        }
        this.createCopy = createCopy;
        // Increment regardless of whether copy will be created or not to return null from getCopy()
        return ++this.copyKey;
    }

    @Override
    public IChunkGet getCopy(final int key) {
        return copies.remove(key);
    }

    @Override
    public void lockCall() {
        this.callLock.lock();
    }

    @Override
    public void unlockCall() {
        this.callLock.unlock();
    }

    @Override
    public int getMaxY() {
        return maxHeight;
    }

    @Override
    public int getMinY() {
        return minHeight;
    }

    // =================================================================================================================
    // Reading
    // =================================================================================================================

    @Override
    public void setLightingToGet(char[][] light, int minSectionPosition, int maxSectionPosition) {
        if (light != null) {
            lightUpdate = true;
            try {
                fillLightNibble(light, LightLayer.BLOCK, minSectionPosition, maxSectionPosition);
            } catch (Throwable e) {
                LOGGER.error("Error setting lighting to get", e);
            }
        }
    }

    @Override
    public void setSkyLightingToGet(char[][] light, int minSectionPosition, int maxSectionPosition) {
        if (light != null) {
            lightUpdate = true;
            try {
                fillLightNibble(light, LightLayer.SKY, minSectionPosition, maxSectionPosition);
            } catch (Throwable e) {
                LOGGER.error("Error setting sky lighting to get", e);
            }
        }
    }

    @Override
    public void setHeightmapToGet(HeightMapType type, int[] data) {
        // height + 1 to match server internal
        BitArrayUnstretched bitArray = new BitArrayUnstretched(MathMan.log2nlz(getChunk().getHeight() + 1), 256);
        bitArray.fromRaw(data);
        Heightmap.Types nativeType = Heightmap.Types.valueOf(type.name());
        Heightmap heightMap = getChunk().heightmaps.get(nativeType);
        if (heightMap != null) {
            heightMap.setRawData(getChunk(), nativeType, bitArray.getData());
        }
    }

    @Override
    public BiomeType getBiomeType(int x, int y, int z) {
        LevelChunkSection section = getSections(false)[(y >> 4) - getMinSectionPosition()];
        Holder<Biome> biome = section.getNoiseBiome(x >> 2, (y & 15) >> 2, z >> 2);
        return NeoForgePlatformAdapter.adapt(biome);
    }

    @Override
    public void removeSectionLighting(int layer, boolean sky) {
        SectionPos sectionPos = SectionPos.of(getChunk().getPos(), layer);
        DataLayer dataLayer = serverLevel.getChunkSource().getLightEngine().getLayerListener(LightLayer.BLOCK)
                .getDataLayerData(sectionPos);
        if (dataLayer != null) {
            lightUpdate = true;
            synchronized (dataLayer) {
                Arrays.fill(dataLayer.getData(), (byte) 0);
            }
        }
        if (sky) {
            DataLayer skyLayer = serverLevel.getChunkSource().getLightEngine().getLayerListener(LightLayer.SKY)
                    .getDataLayerData(sectionPos);
            if (skyLayer != null) {
                lightUpdate = true;
                synchronized (skyLayer) {
                    Arrays.fill(skyLayer.getData(), (byte) 0);
                }
            }
        }
    }

    private FaweCompoundTag blockEntityToTag(BlockEntity blockEntity) {
        return FaweCompoundTag.of(
                () -> (LinCompoundTag) NBTConverter.fromNative(blockEntity.saveWithId(serverLevel.registryAccess()))
        );
    }

    @Override
    public FaweCompoundTag tile(final int x, final int y, final int z) {
        BlockEntity blockEntity = getChunk().getBlockEntity(new BlockPos((x & 15) + (chunkX << 4), y, (z & 15) + (chunkZ << 4)));
        if (blockEntity == null) {
            return null;
        }
        return blockEntityToTag(blockEntity);
    }

    @Override
    public Map<BlockVector3, FaweCompoundTag> tiles() {
        Map<BlockPos, BlockEntity> nmsTiles = getChunk().getBlockEntities();
        if (nmsTiles.isEmpty()) {
            return Collections.emptyMap();
        }
        return AdaptedMap.immutable(nmsTiles, POS_NMS_TO_WE, this::blockEntityToTag);
    }

    @Override
    public int getSkyLight(int x, int y, int z) {
        int layer = y >> 4;
        int alayer = layer - getMinSectionPosition();
        if (skyLight[alayer] == null) {
            skyLight[alayer] = getOrCreateDataLayer(LightLayer.SKY, layer, (byte) 15);
        }
        return skyLight[alayer].get(x & 15, y & 15, z & 15);
    }

    @Override
    public int getEmittedLight(int x, int y, int z) {
        int layer = y >> 4;
        int alayer = layer - getMinSectionPosition();
        if (blockLight[alayer] == null) {
            blockLight[alayer] = getOrCreateDataLayer(LightLayer.BLOCK, layer, (byte) 0);
        }
        return blockLight[alayer].get(x & 15, y & 15, z & 15);
    }

    private DataLayer getOrCreateDataLayer(LightLayer lightLayer, int sectionY, byte fill) {
        SectionPos sectionPos = SectionPos.of(getChunk().getPos(), sectionY);
        LevelLightEngine lightEngine = serverLevel.getChunkSource().getLightEngine();
        DataLayer dataLayer = lightEngine.getLayerListener(lightLayer).getDataLayerData(sectionPos);
        // If the server hasn't generated the section's DataLayer yet, it will be null
        if (dataLayer == null) {
            byte[] bytes = new byte[2048];
            Arrays.fill(bytes, fill);
            dataLayer = new DataLayer(bytes);
            lightEngine.queueSectionData(lightLayer, sectionPos, dataLayer);
        }
        return dataLayer;
    }

    @Override
    public int[] getHeightMap(HeightMapType type) {
        long[] longArray = getChunk().heightmaps.get(Heightmap.Types.valueOf(type.name())).getRawData();
        BitArrayUnstretched bitArray = new BitArrayUnstretched(9, 256, longArray);
        return bitArray.toRaw(new int[256]);
    }

    private FaweCompoundTag entityToTag(Entity entity) {
        CompoundTag tag = new CompoundTag();
        entity.save(tag);
        return FaweCompoundTag.of(() -> (LinCompoundTag) NBTConverter.fromNative(tag));
    }

    @Override
    public @Nullable FaweCompoundTag entity(final UUID uuid) {
        for (Entity e : NeoForgePlatformAdapter.getEntities(getChunk())) {
            if (e.getUUID().equals(uuid)) {
                return entityToTag(e);
            }
        }
        return null;
    }

    @Override
    public Collection<FaweCompoundTag> entities() {
        List<Entity> entities = NeoForgePlatformAdapter.getEntities(getChunk());
        if (entities.isEmpty()) {
            return Collections.emptyList();
        }
        return new EntityFunctionSet<>(entities, this::entityToTag);
    }

    @Override
    public Set<com.sk89q.worldedit.entity.Entity> getFullEntities() {
        List<Entity> entities = NeoForgePlatformAdapter.getEntities(getChunk());
        if (entities.isEmpty()) {
            return Collections.emptySet();
        }
        return new EntityFunctionSet<>(entities, NeoForgeEntity::new);
    }

    /**
     * Lazily mapped view over native entities. Port of FAWE's Bukkit {@code NativeEntityFunctionSet}.
     */
    private static final class EntityFunctionSet<R> extends AbstractSet<R> {

        private final List<Entity> entities;
        private final Function<Entity, R> mapper;

        private EntityFunctionSet(List<Entity> entities, Function<Entity, R> mapper) {
            this.entities = entities;
            this.mapper = mapper;
        }

        @Override
        public int size() {
            return entities.size();
        }

        @Override
        public boolean contains(Object o) {
            if (!(o instanceof com.sk89q.worldedit.entity.Entity e) || e.getState() == null) {
                return false;
            }
            UUID uuid = e.getState().getUUID();
            for (Entity entity : entities) {
                if (entity.getUUID().equals(uuid)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public Iterator<R> iterator() {
            return entities.stream().map(mapper).iterator();
        }

    }

    public CompletableFuture<LevelChunk> ensureLoaded(ServerLevel nmsWorld) {
        return NeoForgePlatformAdapter.ensureLoaded(nmsWorld, chunkX, chunkZ);
    }

    // =================================================================================================================
    // Writing
    // =================================================================================================================

    @SuppressWarnings({"rawtypes", "unchecked"})
    protected <T extends Future<T>> T internalCall(
            IChunkSet set,
            Runnable finalizer,
            int copyKey,
            LevelChunk nmsChunk,
            ServerLevel nmsWorld
    ) throws Exception {
        NeoForgeGetBlocks_Copy copy = createCopy ? new NeoForgeGetBlocks_Copy(nmsChunk) : null;
        if (createCopy) {
            if (copies.containsKey(copyKey)) {
                throw new IllegalStateException("Copy key already used.");
            }
            copies.put(copyKey, copy);
        }
        // Remove existing tiles that are being overwritten (on the main thread). Create a copy so we can remove blocks.
        TaskManager.taskManager().sync(() -> {
            // Promote "pending" block entities (still NBT, e.g. village chests from world generation) first, otherwise
            // they are missing from history and vanilla later warns about a DUMMY block entity in a replaced block.
            for (BlockPos pos : nmsChunk.getBlockEntitiesPos()) {
                if (set.hasSection(pos.getY() >> 4)) {
                    nmsChunk.getBlockEntity(pos);
                }
            }
            Map<BlockPos, BlockEntity> chunkTiles = new HashMap<>(nmsChunk.getBlockEntities());
            for (Map.Entry<BlockPos, BlockEntity> entry : chunkTiles.entrySet()) {
                final BlockPos pos = entry.getKey();
                final int lx = pos.getX() & 15;
                final int ly = pos.getY();
                final int lz = pos.getZ() & 15;
                final int layer = ly >> 4;
                if (!set.hasSection(layer)) {
                    continue;
                }
                int ordinal = set.getBlock(lx, ly, lz).getOrdinal();
                if (ordinal != BlockTypesCache.ReservedIDs.__RESERVED__) {
                    BlockEntity tile = entry.getValue();
                    if (createCopy) {
                        copy.storeTile(tile);
                    }
                    nmsChunk.removeBlockEntity(tile.getBlockPos());
                }
            }
            return null;
        });
        final BiomeType[][] biomes = set.getBiomes();

        int bitMask = 0;
        // Light: positions whose light properties change are re-checked by the vanilla light engine (NeoForgeLighting)
        final boolean relight = set.getSideEffectSet().shouldApply(SideEffect.LIGHTING);
        final LongArrayList lightChecks = relight ? new LongArrayList() : null;
        final LongArrayList sectionStatus = relight ? new LongArrayList() : null;
        final boolean[] emptyFlags = relight ? new boolean[getSectionCount()] : null;
        // Phase 4b: positions that need onRemove/onPlace/block entity creation (NeoForgeBlockCallbacks)
        final boolean callbacks = NeoForgeBlockCallbacks.enabled();
        final LongArrayList callbackPositions = callbacks ? new LongArrayList() : null;
        final IntArrayList callbackChanges = callbacks ? new IntArrayList() : null;
        synchronized (nmsChunk) {
            LevelChunkSection[] levelChunkSections = nmsChunk.getSections();

            for (int layerNo = getMinSectionPosition(); layerNo <= getMaxSectionPosition(); layerNo++) {

                int getSectionIndex = layerNo - getMinSectionPosition();
                int setSectionIndex = layerNo - set.getMinSectionPosition();

                if (!set.hasSection(layerNo)) {
                    // No blocks, but might be biomes present. Handle this lazily.
                    if (biomes == null) {
                        continue;
                    }
                    if (layerNo < set.getMinSectionPosition() || layerNo > set.getMaxSectionPosition()) {
                        continue;
                    }
                    if (biomes[setSectionIndex] != null) {
                        synchronized (super.sectionLocks[getSectionIndex]) {
                            LevelChunkSection existingSection = levelChunkSections[getSectionIndex];
                            if (createCopy && existingSection != null) {
                                copy.storeBiomes(getSectionIndex, existingSection.getBiomes());
                            }
                            if (existingSection == null) {
                                PalettedContainer<Holder<Biome>> biomeData = NeoForgePlatformAdapter.getBiomePalettedContainer(
                                        biomes[setSectionIndex],
                                        biomeRegistry
                                );
                                LevelChunkSection newSection = NeoForgePlatformAdapter.newChunkSection(
                                        layerNo, null, new char[4096], biomeRegistry, biomeData);
                                if (NeoForgePlatformAdapter.setSectionAtomic(
                                        worldKey, chunkPos, levelChunkSections, null, newSection, getSectionIndex)) {
                                    updateGet(nmsChunk, levelChunkSections, newSection, new char[4096], getSectionIndex);
                                } else {
                                    LOGGER.error("Skipping invalid null section. chunk: {}, {} layer: {}",
                                            chunkX, chunkZ, getSectionIndex);
                                }
                            } else {
                                PalettedContainer<Holder<Biome>> paletteBiomes = setBiomesToPalettedContainer(
                                        biomes, setSectionIndex, existingSection.getBiomes());
                                if (paletteBiomes != null) {
                                    NeoForgePlatformAdapter.setBiomesToChunkSection(existingSection, paletteBiomes);
                                }
                            }
                        }
                    }
                    continue;
                }

                bitMask |= 1 << getSectionIndex;

                // setArr is modified by newChunkSection (reserved ids are resolved). This is in order to write changes
                // to this chunk GET when #updateGet is called.
                char[] tmp = set.load(layerNo);
                char[] setArr = new char[tmp.length];
                System.arraycopy(tmp, 0, setArr, 0, tmp.length);

                // synchronise on internal section to avoid circular locking with a continuing edit if the chunk was
                // submitted to keep loaded internal chunks to queue target size.
                synchronized (super.sectionLocks[getSectionIndex]) {

                    LevelChunkSection newSection;
                    LevelChunkSection existingSection = levelChunkSections[getSectionIndex];
                    // Don't attempt to tick section whilst we're editing
                    if (existingSection != null) {
                        NeoForgePlatformAdapter.clearCounts(existingSection);
                    }

                    if (createCopy) {
                        char[] tmpLoad = load(layerNo);
                        char[] copyArr = new char[4096];
                        System.arraycopy(tmpLoad, 0, copyArr, 0, 4096);
                        copy.storeSection(getSectionIndex, copyArr);
                        if (biomes != null && existingSection != null) {
                            copy.storeBiomes(getSectionIndex, existingSection.getBiomes());
                        }
                    }

                    if (existingSection == null) {
                        PalettedContainer<Holder<Biome>> biomeData = biomes == null
                                ? null
                                : NeoForgePlatformAdapter.getBiomePalettedContainer(biomes[setSectionIndex], biomeRegistry);
                        newSection = NeoForgePlatformAdapter.newChunkSection(layerNo, null, setArr, biomeRegistry, biomeData);
                        if (NeoForgePlatformAdapter.setSectionAtomic(
                                worldKey, chunkPos, levelChunkSections, null, newSection, getSectionIndex)) {
                            updateGet(nmsChunk, levelChunkSections, newSection, setArr, getSectionIndex);
                            if (relight) {
                                recordLight(null, setArr, layerNo, null, newSection, lightChecks, sectionStatus, emptyFlags);
                            }
                            if (callbacks) {
                                NeoForgeBlockCallbacks.collect(null, setArr, chunkX, chunkZ, layerNo,
                                        callbackPositions, callbackChanges);
                            }
                            continue;
                        } else {
                            existingSection = levelChunkSections[getSectionIndex];
                            if (existingSection == null) {
                                LOGGER.error("Skipping invalid null section. chunk: {}, {} layer: {}",
                                        chunkX, chunkZ, getSectionIndex);
                                continue;
                            }
                        }
                    }

                    // ensure that the server doesn't try to tick the chunksection while we're editing it. (Again)
                    NeoForgePlatformAdapter.clearCounts(existingSection);
                    DelegateSemaphore lock = NeoForgePlatformAdapter.applyLock(existingSection);

                    // Chunk-send lock before the section lock, same order as the server thread building chunk packets
                    var sendLock = NeoForgePlatformAdapter.lockChunkWrite(worldKey, chunkPos);
                    // Synchronize to prevent further acquisitions
                    try {
                        synchronized (lock) {
                            lock.acquire(); // Wait until we have the lock
                            lock.release();
                            try {
                                sectionLock.writeLock().lock();
                                if (this.getChunk() != nmsChunk) {
                                    this.levelChunk = nmsChunk;
                                    this.sections = null;
                                    this.reset();
                                } else if (existingSection != getSections(false)[getSectionIndex]) {
                                    this.sections[getSectionIndex] = existingSection;
                                    this.reset();
                                } else if (!Arrays.equals(update(getSectionIndex, new char[4096], true), load(layerNo))) {
                                    this.reset(layerNo);
                                }
                            } finally {
                                sectionLock.writeLock().unlock();
                            }

                            PalettedContainer<Holder<Biome>> biomeData = setBiomesToPalettedContainer(
                                    biomes, setSectionIndex, existingSection.getBiomes());

                            // current contents (kept: updateGet replaces the reference, not the array)
                            final char[] oldArr = relight || callbacks ? load(layerNo) : null;
                            newSection = NeoForgePlatformAdapter.newChunkSection(
                                    layerNo,
                                    this::load,
                                    setArr,
                                    biomeRegistry,
                                    biomeData != null ? biomeData : (PalettedContainer<Holder<Biome>>) existingSection.getBiomes()
                            );
                            if (!NeoForgePlatformAdapter.setSectionLocked(
                                    levelChunkSections, existingSection, newSection, getSectionIndex)) {
                                LOGGER.error("Skipping invalid null section. chunk: {}, {} layer: {}",
                                        chunkX, chunkZ, getSectionIndex);
                            } else {
                                updateGet(nmsChunk, levelChunkSections, newSection, setArr, getSectionIndex);
                                if (relight) {
                                    recordLight(oldArr, setArr, layerNo, existingSection, newSection,
                                            lightChecks, sectionStatus, emptyFlags);
                                }
                                if (callbacks) {
                                    NeoForgeBlockCallbacks.collect(oldArr, setArr, chunkX, chunkZ, layerNo,
                                            callbackPositions, callbackChanges);
                                }
                            }
                        }
                    } finally {
                        NeoForgePlatformAdapter.unlockChunkWrite(worldKey, chunkPos, sendLock);
                    }
                }
            }

            if (relight && (!lightChecks.isEmpty() || !sectionStatus.isEmpty())) {
                NeoForgeLighting.schedule(nmsWorld, nmsChunk, chunkX, chunkZ, sectionStatus, emptyFlags, lightChecks);
            }

            Map<HeightMapType, int[]> heightMaps = set.getHeightMaps();
            for (Map.Entry<HeightMapType, int[]> entry : heightMaps.entrySet()) {
                this.setHeightmapToGet(entry.getKey(), entry.getValue());
            }
            this.setLightingToGet(set.getLight(), set.getMinSectionPosition(), set.getMaxSectionPosition());
            this.setSkyLightingToGet(set.getSkyLight(), set.getMinSectionPosition(), set.getMaxSectionPosition());

            // Main-thread tasks, run in this order: mod onRemove, tiles, entity spawns, entity removals, then block
            // entity creation / mod onPlace / neighbour updates
            final boolean runCallbacks = callbacks && !callbackPositions.isEmpty();
            Runnable[] syncTasks = runCallbacks ? new Runnable[5] : null;
            if (runCallbacks) {
                syncTasks[0] = () -> NeoForgeBlockCallbacks.beforeTiles(nmsWorld, nmsChunk, callbackPositions,
                        callbackChanges);
                syncTasks[4] = () -> NeoForgeBlockCallbacks.afterTiles(nmsWorld, nmsChunk, callbackPositions,
                        callbackChanges);
            }

            int bx = chunkX << 4;
            int bz = chunkZ << 4;

            Set<UUID> entityRemoves = set.getEntityRemoves();
            if (entityRemoves != null && !entityRemoves.isEmpty()) {
                if (syncTasks == null) {
                    syncTasks = new Runnable[5];
                }
                syncTasks[3] = () -> {
                    Set<UUID> entitiesRemoved = new HashSet<>();
                    for (Entity entity : NeoForgePlatformAdapter.getEntities(nmsChunk)) {
                        UUID uuid = entity.getUUID();
                        if (entityRemoves.contains(uuid)) {
                            if (createCopy) {
                                copy.storeEntity(entity);
                            }
                            entity.discard();
                            entitiesRemoved.add(uuid);
                            entityRemoves.remove(uuid);
                        }
                    }
                    if (Settings.settings().EXPERIMENTAL.REMOVE_ENTITY_FROM_WORLD_ON_CHUNK_FAIL) {
                        for (UUID uuid : entityRemoves) {
                            Entity entity = nmsWorld.getEntities().get(uuid);
                            if (entity != null) {
                                entity.discard();
                            }
                        }
                    }
                    // Only save entities that were actually removed to history
                    set.getEntityRemoves().clear();
                    set.getEntityRemoves().addAll(entitiesRemoved);
                };
            }

            Collection<FaweCompoundTag> entities = set.entities();
            if (entities != null && !entities.isEmpty()) {
                if (syncTasks == null) {
                    syncTasks = new Runnable[5];
                }
                syncTasks[2] = () -> spawnEntities(set, entities, nmsWorld);
            }

            // set tiles
            Map<BlockVector3, FaweCompoundTag> tiles = set.tiles();
            if (tiles != null && !tiles.isEmpty()) {
                if (syncTasks == null) {
                    syncTasks = new Runnable[5];
                }
                syncTasks[1] = () -> {
                    for (final Map.Entry<BlockVector3, FaweCompoundTag> entry : tiles.entrySet()) {
                        final FaweCompoundTag nativeTag = entry.getValue();
                        final BlockVector3 blockHash = entry.getKey();
                        final int x = blockHash.x() + bx;
                        final int y = blockHash.y();
                        final int z = blockHash.z() + bz;
                        final BlockPos pos = new BlockPos(x, y, z);

                        synchronized (nmsWorld) {
                            BlockEntity tileEntity = nmsWorld.getBlockEntity(pos);
                            if (tileEntity == null || tileEntity.isRemoved()) {
                                nmsWorld.removeBlockEntity(pos);
                                tileEntity = nmsWorld.getBlockEntity(pos);
                            }
                            if (tileEntity != null) {
                                final CompoundTag tag = NBTConverter.toNative(nativeTag.linTag());
                                tag.put("x", IntTag.valueOf(x));
                                tag.put("y", IntTag.valueOf(y));
                                tag.put("z", IntTag.valueOf(z));
                                tileEntity.loadWithComponents(tag, nmsWorld.registryAccess());
                            }
                        }
                    }
                };
            }

            Runnable callback;
            if (bitMask == 0 && biomes == null && !lightUpdate) {
                callback = null;
            } else {
                int finalMask = bitMask != 0 ? bitMask : lightUpdate ? set.getBitMask() : 0;
                callback = () -> {
                    // Set Modified
                    nmsChunk.setLightCorrect(true);
                    nmsChunk.setUnsaved(true);
                    // send to player. Always: light is fixed by the vanilla engine, which sends its own light updates
                    // (there is no FAWE relighter that would send the chunk later, see NeoForgeLighting).
                    this.send();
                    if (finalizer != null) {
                        finalizer.run();
                    }
                };
            }
            if (syncTasks != null) {
                QueueHandler queueHandler = Fawe.instance().getQueueHandler();
                Runnable[] finalSyncTasks = syncTasks;

                // Chain the sync tasks and the callback
                Callable<Future> chain = () -> {
                    try {
                        for (Runnable task : finalSyncTasks) {
                            if (task != null) {
                                task.run();
                            }
                        }
                        if (callback == null) {
                            if (finalizer != null) {
                                queueHandler.async(finalizer, null);
                            }
                            return null;
                        } else {
                            return queueHandler.async(callback, null);
                        }
                    } catch (Throwable e) {
                        LOGGER.error("Error performing final chunk calling at {},{}", chunkX, chunkZ, e);
                        throw e;
                    }
                };
                return (T) (Future) queueHandler.sync(chain);
            } else {
                if (callback == null) {
                    if (finalizer != null) {
                        finalizer.run();
                    }
                } else {
                    callback.run();
                }
            }
        }
        return null;
    }

    private void recordLight(
            @Nullable char[] oldArr,
            char[] newArr,
            int layerNo,
            @Nullable LevelChunkSection oldSection,
            LevelChunkSection newSection,
            LongArrayList lightChecks,
            LongArrayList sectionStatus,
            boolean[] emptyFlags
    ) {
        NeoForgeLighting.collectChanges(oldArr, newArr, chunkX, chunkZ, layerNo, lightChecks);
        boolean wasEmpty = oldSection == null || oldSection.hasOnlyAir();
        boolean isEmpty = newSection.hasOnlyAir();
        if (wasEmpty != isEmpty) {
            emptyFlags[sectionStatus.size()] = isEmpty;
            sectionStatus.add(SectionPos.asLong(chunkX, layerNo, chunkZ));
        }
    }

    private void spawnEntities(IChunkSet set, Collection<FaweCompoundTag> entities, ServerLevel nmsWorld) {
        Iterator<FaweCompoundTag> iterator = entities.iterator();
        while (iterator.hasNext()) {
            final FaweCompoundTag nativeTag = iterator.next();
            final LinCompoundTag linTag = nativeTag.linTag();
            final LinStringTag idTag = linTag.findTag("Id", LinTagType.stringTag());
            final LinListTag<LinDoubleTag> posTag = linTag.findListTag("Pos", LinTagType.doubleTag());
            final LinListTag<LinFloatTag> rotTag = linTag.findListTag("Rotation", LinTagType.floatTag());
            if (idTag == null || posTag == null || rotTag == null) {
                LOGGER.error("Unknown entity tag: {}", nativeTag);
                continue;
            }
            final double x = posTag.get(0).valueAsDouble();
            final double y = posTag.get(1).valueAsDouble();
            final double z = posTag.get(2).valueAsDouble();
            final float yaw = rotTag.get(0).valueAsFloat();
            final float pitch = rotTag.get(1).valueAsFloat();
            final String id = idTag.value();

            EntityType<?> type = EntityType.byString(id).orElse(null);
            if (type == null) {
                continue;
            }
            Entity entity = type.create(nmsWorld);
            if (entity == null) {
                continue;
            }
            final CompoundTag tag = NBTConverter.toNative(linTag);
            for (final String name : Constants.NO_COPY_ENTITY_NBT_FIELDS) {
                tag.remove(name);
            }
            entity.load(tag);
            entity.absMoveTo(x, y, z, yaw, pitch);
            entity.setUUID(NbtUtils.uuid(nativeTag));
            boolean added;
            if (!set.getSideEffectSet().shouldApply(SideEffect.ENTITY_EVENTS)) {
                // Bypass EntityJoinLevelEvent etc.
                added = nmsWorld.entityManager.addNewEntityWithoutEvent(entity);
            } else {
                added = nmsWorld.addFreshEntity(entity);
            }
            if (!added) {
                LOGGER.warn("Error creating entity of type `{}` in world `{}` at location `{},{},{}`",
                        id, worldKey, x, y, z);
                // Unsuccessful create should not be saved to history
                iterator.remove();
            }
        }
    }

    private void updateGet(
            LevelChunk nmsChunk,
            LevelChunkSection[] chunkSections,
            LevelChunkSection section,
            char[] arr,
            int layer
    ) {
        try {
            sectionLock.writeLock().lock();
            if (this.getChunk() != nmsChunk) {
                this.levelChunk = nmsChunk;
                this.sections = new LevelChunkSection[chunkSections.length];
                System.arraycopy(chunkSections, 0, this.sections, 0, chunkSections.length);
                this.reset();
            }
            if (this.sections == null) {
                this.sections = new LevelChunkSection[chunkSections.length];
                System.arraycopy(chunkSections, 0, this.sections, 0, chunkSections.length);
            }
            if (this.sections[layer] != section) {
                this.sections[layer] = section;
            }
        } finally {
            sectionLock.writeLock().unlock();
        }
        this.blocks[layer] = arr;
    }

    public void send() {
        synchronized (sendLock) {
            NeoForgePlatformAdapter.sendChunk(chunkPos, serverLevel, chunkX, chunkZ);
        }
    }

    /**
     * Update a given (nullable) data array to the current data stored in the server's chunk.
     *
     * @param layer      layer index (0 may denote a negative layer in the world, e.g. at y=-32)
     * @param data       array to be updated/filled with data or null
     * @param aggressive if the cached section array should be re-acquired.
     * @return the given array to be filled with data, or a new array if null is given.
     */
    @Override
    public char[] update(int layer, char[] data, boolean aggressive) {
        LevelChunkSection section = getSections(aggressive)[layer];
        // Section is null, return empty array
        if (section == null) {
            data = new char[4096];
            Arrays.fill(data, (char) BlockTypesCache.ReservedIDs.AIR);
            return data;
        }
        if (data == null || data == FaweCache.INSTANCE.EMPTY_CHAR_4096 || data.length != 4096) {
            data = new char[4096]; // new array, will be populated below
        }
        Semaphore lock = NeoForgePlatformAdapter.applyLock(section);
        synchronized (lock) {
            // Efficiently convert ChunkSection to raw data
            try {
                lock.acquire();

                final PalettedContainer<BlockState> blocks = section.getStates();
                final PalettedContainer.Data<BlockState> dataObject = blocks.data;
                final BitStorage bits = dataObject.storage();

                if (bits instanceof ZeroBitStorage) {
                    Arrays.fill(data, NeoForgeBlockStateIds.toOrdinalChar(blocks.get(0, 0, 0)));
                    return data;
                }

                final Palette<BlockState> palette = dataObject.palette();

                final int bitsPerEntry = bits.getBits();
                final long[] blockStates = bits.getRaw();

                new BitArrayUnstretched(bitsPerEntry, 4096, blockStates).toRaw(data);

                if (palette instanceof GlobalPalette) {
                    // The section's palette is the global block palette.
                    int[] ibdToOrdinal = NeoForgeBlockStateIds.ibdToOrdinal();
                    for (int i = 0; i < 4096; i++) {
                        int ordinal = ibdToOrdinal[data[i]];
                        if (ordinal == BlockTypesCache.ReservedIDs.__RESERVED__) {
                            // no FAWE counterpart (beyond FAWE's block state limit)
                            throw NeoForgeBlockStateIds.unsupported(
                                    net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY.byId(data[i]));
                        }
                        data[i] = (char) ordinal;
                    }
                    return data;
                }
                int numPalette = palette.getSize();

                char[] paletteToOrdinal = FaweCache.INSTANCE.PALETTE_TO_BLOCK_CHAR.get();
                try {
                    if (numPalette == 1) {
                        Arrays.fill(data, NeoForgeBlockStateIds.toOrdinalChar(palette.valueFor(0)));
                    } else {
                        for (int i = 0; i < numPalette; i++) {
                            paletteToOrdinal[i] = NeoForgeBlockStateIds.toOrdinalChar(palette.valueFor(i));
                        }
                        for (int i = 0; i < 4096; i++) {
                            data[i] = paletteToOrdinal[data[i]];
                        }
                    }
                } finally {
                    Arrays.fill(paletteToOrdinal, 0, numPalette, Character.MAX_VALUE);
                }
                return data;
            } catch (InterruptedException e) {
                LOGGER.error("Could not read block data from palette", e);
                throw new RuntimeException(e);
            } finally {
                lock.release();
            }
        }
    }

    public LevelChunkSection[] getSections(boolean force) {
        force &= forceLoadSections;
        LevelChunkSection[] tmp = sections;
        if (tmp == null || force) {
            try {
                sectionLock.writeLock().lock();
                tmp = sections;
                if (tmp == null || force) {
                    LevelChunkSection[] chunkSections = getChunk().getSections();
                    tmp = new LevelChunkSection[chunkSections.length];
                    System.arraycopy(chunkSections, 0, tmp, 0, chunkSections.length);
                    sections = tmp;
                }
            } finally {
                sectionLock.writeLock().unlock();
            }
        }
        return tmp;
    }

    public LevelChunk getChunk() {
        LevelChunk levelChunk = this.levelChunk;
        if (levelChunk == null) {
            synchronized (this) {
                levelChunk = this.levelChunk;
                if (levelChunk == null) {
                    try {
                        this.levelChunk = levelChunk = ensureLoaded(this.serverLevel).get();
                    } catch (InterruptedException | ExecutionException e) {
                        LOGGER.error("Could not get chunk at {},{}", chunkX, chunkZ, e);
                        throw new FaweException(
                                TextComponent.of("Could not get chunk at " + chunkX + "," + chunkZ + ": " + e.getMessage()),
                                FaweException.Type.OTHER,
                                false
                        );
                    }
                }
            }
        }
        return levelChunk;
    }

    private void fillLightNibble(char[][] light, LightLayer lightLayer, int minSectionPosition, int maxSectionPosition) {
        for (int Y = 0; Y <= maxSectionPosition - minSectionPosition; Y++) {
            if (light[Y] == null) {
                continue;
            }
            DataLayer dataLayer = getOrCreateDataLayer(lightLayer, Y + minSectionPosition,
                    lightLayer == LightLayer.SKY ? (byte) 15 : (byte) 0);
            synchronized (dataLayer) {
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            int i = y << 8 | z << 4 | x;
                            if (light[Y][i] < 16) {
                                dataLayer.set(x, y, z, light[Y][i]);
                            }
                        }
                    }
                }
            }
        }
    }

    @Nullable
    private PalettedContainer<Holder<Biome>> setBiomesToPalettedContainer(
            @Nullable final BiomeType[][] biomes,
            final int sectionIndex,
            final PalettedContainerRO<Holder<Biome>> data
    ) {
        BiomeType[] sectionBiomes;
        if (biomes == null || (sectionBiomes = biomes[sectionIndex]) == null) {
            return null;
        }
        PalettedContainer<Holder<Biome>> biomeData = data.recreate();
        for (int y = 0, index = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++, index++) {
                    BiomeType biomeType = sectionBiomes[index];
                    Holder<Biome> holder = biomeType == null ? null : NeoForgePlatformAdapter.adapt(biomeType, biomeRegistry);
                    biomeData.set(x, y, z, holder != null ? holder : data.get(x, y, z));
                }
            }
        }
        return biomeData;
    }

    @Override
    public boolean hasSection(int layer) {
        layer -= getMinSectionPosition();
        return getSections(false)[layer] != null;
    }

    @Override
    public boolean hasNonEmptySection(int layer) {
        layer -= getMinSectionPosition();
        LevelChunkSection section = getSections(false)[layer];
        return section != null && !section.hasOnlyAir();
    }

    @Override
    public boolean trim(boolean aggressive) {
        synchronized (this) {
            if (sections == null && (!aggressive || levelChunk == null)) {
                skyLight = new DataLayer[getSectionCount()];
                blockLight = new DataLayer[getSectionCount()];
                return !aggressive || super.trim(true);
            }
        }
        if (aggressive) {
            sectionLock.writeLock().lock();
            try {
                synchronized (this) {
                    skyLight = new DataLayer[getSectionCount()];
                    blockLight = new DataLayer[getSectionCount()];
                    sections = null;
                    levelChunk = null;
                    return super.trim(true);
                }
            } finally {
                sectionLock.writeLock().unlock();
            }
        }
        synchronized (this) {
            for (int i = getMinSectionPosition(); i <= getMaxSectionPosition(); i++) {
                int layer = i - getMinSectionPosition();
                if (!hasSection(i) || super.blocks[layer] == null) {
                    continue;
                }
                LevelChunkSection existing = getSections(true)[layer];
                Palette<BlockState> palette = existing.getStates().data.palette();
                if (!(palette instanceof GlobalPalette) && palette.getSize() == 1) {
                    // If the cached palette size is 1 then no blocks can have been changed i.e. do not need to update.
                    continue;
                }
                super.trim(false, i);
            }
            return true;
        }
    }

}
