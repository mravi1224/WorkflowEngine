package com.engine.engine_server.worker;

import com.engine.engine_server.worker.TaskClaimRepository.ClaimedTask;
import com.engine.engine_server.worker.TaskHeartbeat.LostReason;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Component
@Profile("!api")
public class HeartbeatService {
    private static final Logger log = LoggerFactory.getLogger(HeartbeatService.class);

    private final TaskClaimRepository claimRepository;
    private final int heartbeatSeconds;
    private final int leaseSeconds;
    private final ScheduledThreadPoolExecutor scheduler;
    private final Set<TaskHeartbeat> active = ConcurrentHashMap.newKeySet();

    public HeartbeatService(
            TaskClaimRepository claimRepository,
            @Value("${engine.worker.heartbeat-seconds:10}") int heartbeatSeconds,
            @Value("${engine.worker.lease-seconds:30}") int leaseSeconds) {
        if (heartbeatSeconds <= 0 || leaseSeconds <= 0) {
            throw new IllegalStateException(
                    "Heartbeat and lease seconds must both be positive: heartbeat="
                            + heartbeatSeconds + ", lease=" + leaseSeconds);
        }
        if (heartbeatSeconds * 2 >= leaseSeconds) {
            throw new IllegalStateException(
                    "heartbeatSeconds * 2 must be less than leaseSeconds: heartbeat="
                            + heartbeatSeconds + ", lease=" + leaseSeconds);
        }
        this.claimRepository = claimRepository;
        this.heartbeatSeconds = heartbeatSeconds;
        this.leaseSeconds = leaseSeconds;
        this.scheduler = new ScheduledThreadPoolExecutor(
                1,
                runnable -> {
                    Thread thread = Executors.defaultThreadFactory().newThread(runnable);
                    thread.setName("task-heartbeat");
                    thread.setDaemon(true);
                    return thread;
                });
    }

    public TaskHeartbeat start(ClaimedTask claimed) {
        TaskHeartbeat handle = new TaskHeartbeat();
        active.add(handle);
        handle.onStop(() -> active.remove(handle));
        Thread handlerThread = Thread.currentThread();
        final long[] lastSuccess = {System.nanoTime()};

        ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(() -> {
            try {
                if (handle.isStopped()) {
                    return;
                }
                boolean renewed = claimRepository.renewLease(
                        claimed.taskId(), claimed.leaseOwner(), claimed.attempt(), leaseSeconds);
                if (renewed) {
                    lastSuccess[0] = System.nanoTime();
                    log.debug("Renewed lease task={} attempt={} owner={}",
                            claimed.taskId(), claimed.attempt(), claimed.leaseOwner());
                    return;
                }
                log.warn("Task lease rejected task={} attempt={} owner={} reason=LEASE_REJECTED",
                        claimed.taskId(), claimed.attempt(), claimed.leaseOwner());
                handle.markLost(LostReason.LEASE_REJECTED);
            } catch (Throwable exception) {
                long unreachableNanos = TimeUnit.SECONDS.toNanos((long) leaseSeconds);
                if (System.nanoTime() - lastSuccess[0] >= unreachableNanos) {
                    log.warn("Task lease unreachable task={} attempt={} owner={} reason=UNREACHABLE",
                            claimed.taskId(), claimed.attempt(), claimed.leaseOwner(),
                            exception);
                    handle.markLost(LostReason.UNREACHABLE);
                } else {
                    log.warn("Heartbeat renewal failed; retrying task={} attempt={} owner={}",
                            claimed.taskId(), claimed.attempt(), claimed.leaseOwner(),
                            exception);
                }
            }
        }, heartbeatSeconds, heartbeatSeconds, TimeUnit.SECONDS);
        handle.attach(future, handlerThread);
        return handle;
    }

    int activeCount() {
        active.removeIf(TaskHeartbeat::isStopped);
        return active.size();
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
    }

}
