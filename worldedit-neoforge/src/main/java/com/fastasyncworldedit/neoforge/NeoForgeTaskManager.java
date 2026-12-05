package com.fastasyncworldedit.neoforge;

import com.fastasyncworldedit.core.util.TaskManager;
import com.sk89q.worldedit.internal.util.LogManagerCompat;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FAWE task scheduler for NeoForge.
 * <p>
 * Sync tasks run on the server thread and are driven by {@link #onServerTick()} (called from
 * {@code ServerTickEvent.Post}). Async tasks run on a daemon thread pool; their delays use 50 ms per tick.
 */
public class NeoForgeTaskManager extends TaskManager {

    private static final Logger LOGGER = LogManagerCompat.getLogger();
    private static final long MILLIS_PER_TICK = 50;

    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, SyncTask> syncTasks = new ConcurrentHashMap<>();
    private final Map<Integer, ScheduledFuture<?>> asyncTasks = new ConcurrentHashMap<>();
    private final ScheduledExecutorService asyncExecutor;
    private volatile long currentTick;

    public NeoForgeTaskManager() {
        AtomicInteger threadIds = new AtomicInteger();
        this.asyncExecutor = Executors.newScheduledThreadPool(
                Math.max(2, Runtime.getRuntime().availableProcessors()),
                runnable -> {
                    Thread thread = new Thread(runnable, "FAWE NeoForge Async #" + threadIds.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }
        );
    }

    /**
     * Run due sync tasks. Must be called once per server tick on the server thread.
     */
    public void onServerTick() {
        long tick = ++currentTick;
        for (Map.Entry<Integer, SyncTask> entry : syncTasks.entrySet()) {
            SyncTask task = entry.getValue();
            if (task.nextTick > tick) {
                continue;
            }
            if (task.interval > 0) {
                task.nextTick = tick + task.interval;
            } else {
                syncTasks.remove(entry.getKey());
            }
            try {
                task.runnable.run();
            } catch (Throwable t) {
                LOGGER.error("Error while running FAWE sync task", t);
            }
        }
    }

    public void shutdown() {
        syncTasks.clear();
        asyncExecutor.shutdownNow();
    }

    private int scheduleSync(Runnable runnable, int delay, int interval) {
        int id = ids.incrementAndGet();
        // delay 0 still means "next tick", like Bukkit's scheduler
        syncTasks.put(id, new SyncTask(runnable, currentTick + Math.max(1, delay), interval));
        return id;
    }

    private Runnable logging(Runnable runnable) {
        return () -> {
            try {
                runnable.run();
            } catch (Throwable t) {
                LOGGER.error("Error while running FAWE async task", t);
            }
        };
    }

    @Override
    public int repeat(@Nonnull Runnable runnable, int interval) {
        return scheduleSync(runnable, interval, Math.max(1, interval));
    }

    @Override
    public int repeatAsync(@Nonnull Runnable runnable, int interval) {
        int id = ids.incrementAndGet();
        long period = Math.max(1, interval) * MILLIS_PER_TICK;
        asyncTasks.put(id, asyncExecutor.scheduleAtFixedRate(logging(runnable), period, period, TimeUnit.MILLISECONDS));
        return id;
    }

    @Override
    public void async(@Nonnull Runnable runnable) {
        asyncExecutor.execute(logging(runnable));
    }

    @Override
    public void task(@Nonnull Runnable runnable) {
        scheduleSync(runnable, 0, 0);
    }

    @Override
    public void later(@Nonnull Runnable runnable, int delay) {
        scheduleSync(runnable, delay, 0);
    }

    @Override
    public void laterAsync(@Nonnull Runnable runnable, int delay) {
        asyncExecutor.schedule(logging(runnable), Math.max(0, delay) * MILLIS_PER_TICK, TimeUnit.MILLISECONDS);
    }

    @Override
    public void cancel(int task) {
        if (task == -1) {
            return;
        }
        syncTasks.remove(task);
        ScheduledFuture<?> future = asyncTasks.remove(task);
        if (future != null) {
            future.cancel(false);
        }
    }

    private static final class SyncTask {

        private final Runnable runnable;
        private final int interval;
        private volatile long nextTick;

        private SyncTask(Runnable runnable, long nextTick, int interval) {
            this.runnable = runnable;
            this.nextTick = nextTick;
            this.interval = interval;
        }

    }

}
