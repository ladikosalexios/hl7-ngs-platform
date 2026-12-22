package com.hl7ngs.gateway.dedup;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe, bounded LRU cache of MSH-10 control IDs that succeeded with AA.
 * Also coordinates concurrent in-flight MLLP deliveries of the same MSH-10 via lock striping.
 */
public class ProcessedMessageCache {

    private static final int LOCK_STRIPES = 64;

    private final ReentrantLock cacheLock = new ReentrantLock();
    private final Map<String, Boolean> completedControlIds;
    private final ReentrantLock[] inFlightStripes;

    public ProcessedMessageCache(int maxSize) {
        if (maxSize < 1) {
            throw new IllegalArgumentException("maxSize must be >= 1");
        }
        this.completedControlIds = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > maxSize;
            }
        };
        this.inFlightStripes = new ReentrantLock[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            this.inFlightStripes[i] = new ReentrantLock();
        }
    }

    public boolean isAlreadyProcessed(String messageControlId) {
        if (messageControlId == null || messageControlId.isBlank()) {
            return false;
        }
        cacheLock.lock();
        try {
            return completedControlIds.get(messageControlId) != null;
        } finally {
            cacheLock.unlock();
        }
    }

    public void markProcessed(String messageControlId) {
        if (messageControlId == null || messageControlId.isBlank()) {
            return;
        }
        cacheLock.lock();
        try {
            completedControlIds.put(messageControlId, Boolean.TRUE);
        } finally {
            cacheLock.unlock();
        }
    }

    public <T> T executeWithControlIdLock(String messageControlId, Callable<T> action) throws Exception {
        if (messageControlId == null || messageControlId.isBlank()) {
            return action.call();
        }
        ReentrantLock stripe = inFlightStripes[Math.floorMod(messageControlId.hashCode(), LOCK_STRIPES)];
        stripe.lock();
        try {
            return action.call();
        } finally {
            stripe.unlock();
        }
    }

    public int size() {
        cacheLock.lock();
        try {
            return completedControlIds.size();
        } finally {
            cacheLock.unlock();
        }
    }

    public void clear() {
        cacheLock.lock();
        try {
            completedControlIds.clear();
        } finally {
            cacheLock.unlock();
        }
    }
}
