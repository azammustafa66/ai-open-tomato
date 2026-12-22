package com.tomato.live.dispatch.service;

import com.tomato.live.dispatch.config.DispatchProperties;
import com.tomato.live.dispatch.model.DispatchJob;
import com.tomato.live.dispatch.repository.DispatchJobs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * DISPATCH_WORKERS virtual threads polling the job queue, off the HTTP path. Each poll claims a batch with
 * FOR UPDATE SKIP LOCKED, so workers never share a job; a job that throws is logged and left to its lease, after
 * which any worker picks it up again.
 */
@Component
@Slf4j
public class DispatchWorker implements SmartLifecycle {

    static final int BATCH = 10;
    static final Duration POLL_INTERVAL = Duration.ofMillis(200);
    static final Duration LEASE = Duration.ofSeconds(15);

    private final DispatchJobs jobs;
    private final Dispatcher dispatcher;
    private final OfferTimeouts timeouts;
    private final TransactionTemplate transactions;
    private final int workers;
    private final List<Thread> threads = new ArrayList<>();
    private volatile boolean running;

    DispatchWorker(DispatchJobs jobs, Dispatcher dispatcher, OfferTimeouts timeouts, TransactionTemplate transactions,
            DispatchProperties properties) {
        this.jobs = jobs;
        this.dispatcher = dispatcher;
        this.timeouts = timeouts;
        this.transactions = transactions;
        this.workers = properties.workers();
    }

    /** Claims and runs one batch of due jobs. Returns how many were claimed (0: nothing was due). */
    public int runOnce() {
        List<DispatchJob> claimed = transactions.execute(status -> jobs.claim(BATCH, LEASE));
        for (DispatchJob job : claimed) {
            runSafely(job);
        }
        return claimed.size();
    }

    private void runSafely(DispatchJob job) {
        try {
            switch (job.kind()) {
                case DISPATCH -> dispatcher.run(job);
                case OFFER_TIMEOUT -> timeouts.run(job);
            }
        } catch (RuntimeException e) {
            log.error("Dispatch job {} ({} for order {}) failed; it runs again when its lease ends",
                    job.id(), job.kind(), job.orderId(), e);
        }
    }

    private void poll() {
        while (running) {
            try {
                if (runOnce() == 0) {
                    Thread.sleep(POLL_INTERVAL);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.error("Dispatch poll failed; retrying after {}", POLL_INTERVAL, e);
                sleepQuietly();
            }
        }
    }

    private static void sleepQuietly() {
        try {
            Thread.sleep(POLL_INTERVAL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public synchronized void start() {
        running = true;
        for (int i = 0; i < workers; i++) {
            threads.add(Thread.ofVirtual().name("dispatch-worker-" + i).start(this::poll));
        }
        log.info("Started {} dispatch workers", workers);
    }

    @Override
    public synchronized void stop() {
        running = false;
        threads.forEach(Thread::interrupt);
        for (Thread thread : threads) {
            try {
                thread.join(LEASE.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        threads.clear();
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
