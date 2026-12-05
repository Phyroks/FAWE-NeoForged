package com.fastasyncworldedit.neoforge;

import com.fastasyncworldedit.core.queue.implementation.QueueHandler;

/**
 * NeoForge queue handler.
 * <p>
 * TODO(phase 3): freeze block physics while chunks are written in parallel (Bukkit: ChunkListener.physicsFreeze).
 * Not needed while edits go through WorldNativeAccess (fast-placement disabled).
 */
public class NeoForgeQueueHandler extends QueueHandler {

    @Override
    public void startUnsafe(boolean parallel) {
    }

    @Override
    public void endUnsafe(boolean parallel) {
    }

}
