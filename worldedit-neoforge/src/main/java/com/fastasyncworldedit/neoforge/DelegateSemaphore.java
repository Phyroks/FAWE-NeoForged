package com.fastasyncworldedit.neoforge;

import java.util.concurrent.Semaphore;

/**
 * Replaces the semaphore of a section's vanilla {@code ThreadingDetector}. Vanilla uses {@code tryAcquire} and crashes
 * ("Accessing PalettedContainer from multiple threads") if FAWE holds the section; with this delegate it waits instead.
 * Copy of FAWE's Bukkit {@code DelegateSemaphore}.
 */
public class DelegateSemaphore extends Semaphore {

    private final Semaphore delegate;

    public DelegateSemaphore(int permits, Semaphore delegate) {
        super(permits);
        this.delegate = delegate;
    }

    @Override
    public synchronized boolean tryAcquire() {
        if (delegate == null) {
            return true;
        }
        try {
            this.delegate.acquire();
            return true;
        } catch (InterruptedException e) {
            return true;
        }
    }

    @Override
    public synchronized void acquire() throws InterruptedException {
        if (delegate == null) {
            return;
        }
        this.delegate.acquire();
    }

    @Override
    public void release() {
        if (delegate == null) {
            return;
        }
        this.delegate.release();
    }

}
