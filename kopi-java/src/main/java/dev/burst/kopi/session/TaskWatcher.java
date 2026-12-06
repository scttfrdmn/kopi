package dev.burst.kopi.session;

import dev.burst.kopi.KopiException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import software.amazon.awssdk.core.async.AsyncResponseTransformer;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.Container;
import software.amazon.awssdk.services.ecs.model.ContainerOverride;
import software.amazon.awssdk.services.ecs.model.DescribeTasksRequest;
import software.amazon.awssdk.services.ecs.model.DesiredStatus;
import software.amazon.awssdk.services.ecs.model.KeyValuePair;
import software.amazon.awssdk.services.ecs.model.ListTasksRequest;
import software.amazon.awssdk.services.ecs.model.ListTasksResponse;
import software.amazon.awssdk.services.ecs.model.Task;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Waits for a session's tasks to reach a terminal status.
 *
 * <p>It reads the S3 status files every {@link Session#pollIntervalMs}. Every
 * {@link Session#livenessIntervalMs} it also asks ECS whether the workers of
 * unfinished tasks are still alive. When every ECS task launched for a burst
 * task has stopped and the burst task still has no terminal status (image pull
 * failure, OOM kill, crash, Spot interruption), it writes the task's
 * {@code .error} and status {@code failed} on the worker's behalf, as aji does.
 *
 * <p>Tasks are found with {@code ListTasks} by the session's task definition
 * family and desired status, then {@code DescribeTasks}. ECS keeps stopped
 * tasks visible for about an hour. If ECS cannot be queried (for example the
 * caller lacks {@code ecs:ListTasks}), it logs a warning once and relies on
 * the status files and the timeout.
 */
final class TaskWatcher {

    private static final Logger LOG = LoggerFactory.getLogger(TaskWatcher.class);

    /** DescribeTasks accepts at most 100 tasks per call. */
    private static final int DESCRIBE_BATCH = 100;

    private final S3AsyncClient s3;
    private final EcsClient ecs;
    private final String cluster;
    private final String bucket;
    private final String sessionId;
    private final String[] statuses;
    private boolean livenessWarned;

    TaskWatcher(S3AsyncClient s3, EcsClient ecs, String cluster, String bucket,
                String sessionId, int taskCount) {
        this.s3 = s3;
        this.ecs = ecs;
        this.cluster = cluster;
        this.bucket = bucket;
        this.sessionId = sessionId;
        this.statuses = new String[taskCount];
    }

    static boolean isTerminal(String status) {
        return "done".equals(status) || "partial".equals(status) || "failed".equals(status);
    }

    /**
     * Blocks until every task has a terminal status.
     *
     * @param deadlineMs wall-clock deadline ({@link Long#MAX_VALUE} for none)
     * @throws KopiException on timeout or interruption
     */
    void waitAll(long deadlineMs) throws KopiException {
        long lastLiveness = System.currentTimeMillis();
        while (true) {
            if (System.currentTimeMillis() >= deadlineMs) {
                throw new KopiException("timeout waiting for session " + sessionId);
            }

            refresh();
            if (!allTerminal()
                    && System.currentTimeMillis() - lastLiveness >= Session.livenessIntervalMs) {
                checkLiveness();
                lastLiveness = System.currentTimeMillis();
            }
            LOG.debug("kopi polling: {}/{} tasks done", terminalCount(), statuses.length);
            if (allTerminal()) return;

            try {
                Thread.sleep(Session.pollIntervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new KopiException("interrupted while polling results", e);
            }
        }
    }

    /** Re-reads the status file of every unfinished task; a missing one stays pending. */
    private void refresh() {
        List<CompletableFuture<String>> reads = new ArrayList<>(statuses.length);
        for (int i = 0; i < statuses.length; i++) {
            if (isTerminal(statuses[i])) {
                reads.add(null);
                continue;
            }
            String key = Session.statusKey(sessionId, Session.taskId(i));
            reads.add(s3.getObject(
                    GetObjectRequest.builder().bucket(bucket).key(key).build(),
                    AsyncResponseTransformer.toBytes()
            ).handle((resp, ex) -> ex != null ? null : resp.asUtf8String().trim()));
        }
        for (int i = 0; i < statuses.length; i++) {
            CompletableFuture<String> read = reads.get(i);
            if (read == null) continue;
            String status = read.join();
            if (status != null) statuses[i] = status;
        }
    }

    private boolean allTerminal() {
        for (String s : statuses) {
            if (!isTerminal(s)) return false;
        }
        return true;
    }

    private int terminalCount() {
        int n = 0;
        for (String s : statuses) {
            if (isTerminal(s)) n++;
        }
        return n;
    }

    /** Marks every unfinished task whose ECS task(s) all stopped as failed. */
    void checkLiveness() {
        List<Task> tasks;
        try {
            tasks = listSessionTasks();
        } catch (Exception e) {
            if (!livenessWarned) {
                LOG.warn("kopi: cannot check ECS task state ({}); waiting on S3 status files only",
                        e.getMessage());
            }
            livenessWarned = true;
            return;
        }

        Map<String, List<Task>> byTaskId = new HashMap<>();
        for (Task t : tasks) {
            String burstTaskId = burstTaskId(t);
            if (burstTaskId != null) {
                byTaskId.computeIfAbsent(burstTaskId, k -> new ArrayList<>()).add(t);
            }
        }

        for (int i = 0; i < statuses.length; i++) {
            if (isTerminal(statuses[i])) continue;
            String tid = Session.taskId(i);
            Task stopped = stoppedTask(byTaskId.get(tid));
            if (stopped == null) continue;

            // The worker may have written its final status just before it exited.
            String statusKey = Session.statusKey(sessionId, tid);
            try {
                String status = S3Io.getText(s3, bucket, statusKey);
                if (isTerminal(status)) {
                    statuses[i] = status;
                    continue;
                }
            } catch (Exception e) {
                if (!S3Io.isNoSuchKey(e)) continue; // cannot tell; try again next time
            }

            String reason = stoppedTaskReason(stopped);
            try {
                S3Io.putText(s3, bucket, Session.errorKey(sessionId, tid), reason);
                S3Io.putText(s3, bucket, statusKey, "failed");
            } catch (Exception e) {
                LOG.warn("kopi: marking {} failed: {}", tid, e.getMessage());
                continue;
            }
            LOG.warn("kopi: {} failed: {}", tid, reason);
            statuses[i] = "failed";
        }
    }

    /** The session's ECS tasks with desired status RUNNING or STOPPED. */
    private List<Task> listSessionTasks() {
        String family = "burst-" + sessionId;
        Set<String> arns = new LinkedHashSet<>();
        for (DesiredStatus desired : new DesiredStatus[]{DesiredStatus.RUNNING, DesiredStatus.STOPPED}) {
            String next = null;
            do {
                ListTasksResponse resp = ecs.listTasks(ListTasksRequest.builder()
                        .cluster(cluster)
                        .family(family)
                        .desiredStatus(desired)
                        .nextToken(next)
                        .build());
                arns.addAll(resp.taskArns());
                next = resp.nextToken();
            } while (next != null && !next.isEmpty());
        }

        List<String> all = new ArrayList<>(arns);
        List<Task> tasks = new ArrayList<>(all.size());
        for (int i = 0; i < all.size(); i += DESCRIBE_BATCH) {
            List<String> batch = all.subList(i, Math.min(i + DESCRIBE_BATCH, all.size()));
            // Failures are tasks that vanished between the two calls; nothing to report.
            tasks.addAll(ecs.describeTasks(DescribeTasksRequest.builder()
                    .cluster(cluster)
                    .tasks(batch)
                    .build()).tasks());
        }
        return tasks;
    }

    /** The BURST_TASK_ID kopi set in the task's container overrides, or null. */
    private static String burstTaskId(Task t) {
        if (t.overrides() == null) return null;
        for (ContainerOverride co : t.overrides().containerOverrides()) {
            for (KeyValuePair kv : co.environment()) {
                if ("BURST_TASK_ID".equals(kv.name())) return kv.value();
            }
        }
        return null;
    }

    /**
     * The ECS task to report if every ECS task launched for a burst task has
     * stopped; null if there is none yet or one is still alive.
     */
    private static Task stoppedTask(List<Task> ts) {
        if (ts == null || ts.isEmpty()) return null;
        for (Task t : ts) {
            if (!"STOPPED".equals(t.lastStatus())) return null;
        }
        return ts.get(ts.size() - 1);
    }

    /**
     * Why a worker's ECS task stopped, e.g.
     * {@code ECS task stopped: CannotPullContainerError: ... (exit 1)}.
     */
    static String stoppedTaskReason(Task t) {
        String detail = null;
        Integer exitCode = null;
        for (Container c : t.containers()) {
            if (detail == null && c.reason() != null && !c.reason().isBlank()) detail = c.reason();
            if (exitCode == null) exitCode = c.exitCode();
        }
        if (detail == null && t.stoppedReason() != null && !t.stoppedReason().isBlank()) {
            detail = t.stoppedReason();
        }
        if (detail == null && t.stopCode() != null) detail = t.stopCodeAsString();
        if (detail == null) detail = "no reason reported";
        String msg = "ECS task stopped: " + detail;
        if (exitCode != null) msg += " (exit " + exitCode + ")";
        return msg;
    }
}
