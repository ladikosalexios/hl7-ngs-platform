package com.hl7ngs.gateway.dedup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProcessedMessageCacheTest {

    @Test
    void evictsLeastRecentlyUsedEntriesWhenMaxSizeExceeded() {
        ProcessedMessageCache cache = new ProcessedMessageCache(3);

        cache.markProcessed("MSG-1");
        cache.markProcessed("MSG-2");
        cache.markProcessed("MSG-3");

        // Touch MSG-1 so MSG-2 becomes least recently used
        assertThat(cache.isAlreadyProcessed("MSG-1")).isTrue();

        cache.markProcessed("MSG-4");

        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.isAlreadyProcessed("MSG-1")).isTrue();
        assertThat(cache.isAlreadyProcessed("MSG-2")).isFalse();
        assertThat(cache.isAlreadyProcessed("MSG-3")).isTrue();
        assertThat(cache.isAlreadyProcessed("MSG-4")).isTrue();
    }

    @Test
    void serializesConcurrentCallsForSameControlIdSoWorkRunsOnce() throws Exception {
        ProcessedMessageCache cache = new ProcessedMessageCache(100);
        AtomicInteger downstreamExecutions = new AtomicInteger(0);
        int threads = 12;
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);

        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                tasks.add(() -> {
                    startGate.await();
                    return cache.executeWithControlIdLock("MSG-RACE-1", () -> {
                        if (cache.isAlreadyProcessed("MSG-RACE-1")) {
                            return "REPLAY_AA";
                        }
                        downstreamExecutions.incrementAndGet();
                        Thread.sleep(15);
                        cache.markProcessed("MSG-RACE-1");
                        return "FIRST_AA";
                    });
                });
            }

            List<Future<String>> futures = new ArrayList<>();
            for (Callable<String> task : tasks) {
                futures.add(pool.submit(task));
            }
            startGate.countDown();

            List<String> outcomes = new ArrayList<>();
            for (Future<String> future : futures) {
                outcomes.add(future.get());
            }

            assertThat(downstreamExecutions.get()).isEqualTo(1);
            assertThat(outcomes).containsOnlyOnce("FIRST_AA");
            assertThat(outcomes.stream().filter("REPLAY_AA"::equals).count()).isEqualTo(threads - 1);
        } finally {
            pool.shutdownNow();
        }
    }
}
