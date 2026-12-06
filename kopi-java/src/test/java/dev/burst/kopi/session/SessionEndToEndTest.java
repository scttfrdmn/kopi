package dev.burst.kopi.session;

import dev.burst.kopi.KopiException;
import dev.burst.kopi.MapOptions;
import dev.burst.kopi.PartialException;
import dev.burst.kopi.PartialResult;
import dev.burst.kopi.config.Config;
import dev.burst.kopi.registry.FunctionRegistry;
import dev.burst.kopi.worker.WorkerTestAccess;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.IntNode;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs whole sessions against in-memory S3, ECS and EC2. Launched tasks run
 * the real worker code in-process unless a test makes them die or hang.
 * Nothing here calls AWS.
 */
class SessionEndToEndTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration LIMIT = Duration.ofSeconds(20);

    private FakeS3 s3;
    private FakeEcs ecs;
    /** Per burst task ID: what its ECS task does instead of running the worker. */
    private Map<String, FakeEcs.Behavior> overrides;

    @BeforeAll
    static void registerFunctions() {
        FunctionRegistry.register("e2e_double", Integer.class, Integer.class, x -> x * 2);
        FunctionRegistry.register("e2e_half", Integer.class, Integer.class, x -> {
            if (x % 2 != 0) throw new IllegalArgumentException("odd: " + x);
            return x / 2;
        });
    }

    @BeforeEach
    void fakes() {
        s3 = new FakeS3();
        ecs = new FakeEcs();
        overrides = new HashMap<>();
        ecs.behavior = (fake, arn, tid, env) -> {
            FakeEcs.Behavior b = overrides.get(tid);
            if (b != null) {
                b.onRun(fake, arn, tid, env);
                return;
            }
            try {
                WorkerTestAccess.runTask(s3, env.get("BURST_S3_BUCKET"), env.get("BURST_SESSION_ID"), tid);
                fake.stop(arn, null, 0, "Essential container in task exited");
            } catch (Throwable t) {
                fake.stop(arn, null, 1, "Essential container in task exited");
            }
        };
        AwsClients clients = new AwsClients(s3, ecs, new FakeEc2());
        Session.clientFactory = region -> clients;
        Session.pollIntervalMs = 10;
        Session.livenessIntervalMs = 50;
    }

    @AfterEach
    void restore() {
        Session.clientFactory = AwsClients::forRegion;
        Session.pollIntervalMs = 2_000;
        Session.livenessIntervalMs = 15_000;
    }

    private static List<JsonNode> items(int n) {
        List<JsonNode> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(IntNode.valueOf(i));
        return out;
    }

    private static MapOptions threeWorkers() {
        return MapOptions.defaults().workers(3).cpu(1).memoryGb(2);
    }

    private JsonNode manifest() throws Exception {
        List<String> keys = s3.keysWithSuffix("/manifest.json");
        assertEquals(1, keys.size(), "one manifest: " + keys);
        return MAPPER.readTree(s3.text(keys.get(0)));
    }

    // ---------- basic map ----------

    @Test
    void mapReturnsResultsInInputOrder() throws Exception {
        List<Integer> out = assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(10), "e2e_double", Integer.class, threeWorkers()));

        assertEquals(List.of(0, 2, 4, 6, 8, 10, 12, 14, 16, 18), out);
        assertEquals(3, ecs.runs.size(), "one ECS task per chunk");
    }

    @Test
    void itemFailuresRaisePartialExceptionAtOriginalPositions() {
        PartialException e = assertThrows(PartialException.class, () -> assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(6), "e2e_half", Integer.class, threeWorkers())));

        assertEquals(java.util.Arrays.asList(0, null, 1, null, 2, null), e.getResults());
        assertEquals(java.util.Arrays.asList(null, "odd: 1", null, "odd: 3", null, "odd: 5"), e.getErrors());
        assertEquals(3, e.getFailed());
        assertEquals(3, e.getSucceeded());
    }

    // ---------- #11: a worker that fails as a whole ----------

    @Test
    void wholeTaskFailureContributesOneErrorPerItemOfItsChunk() throws Exception {
        // task-0001's worker cannot parse its task file.
        overrides.put("task-0001", (fake, arn, tid, env) -> {
            String sid = env.get("BURST_SESSION_ID");
            s3.putText(Session.taskKey(sid, tid), "{not json");
            try {
                WorkerTestAccess.runTask(s3, env.get("BURST_S3_BUCKET"), sid, tid);
            } catch (Throwable expected) {
                // the worker exits 1
            }
            fake.stop(arn, null, 1, "Essential container in task exited");
        });

        // 7 items over 3 workers: chunks of 2, 2 and 3 items.
        PartialException e = assertThrows(PartialException.class, () -> assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(7), "e2e_double", Integer.class, threeWorkers())));

        assertEquals(java.util.Arrays.asList(0, 2, null, null, 8, 10, 12), e.getResults());
        assertEquals(2, e.getFailed());
        assertEquals(5, e.getSucceeded());
        for (int i : new int[]{2, 3}) {
            assertTrue(e.getErrors().get(i).startsWith("deserializing task: "), e.getErrors().get(i));
        }
        assertTrue(s3.puts.stream().anyMatch(k -> k.endsWith("/tasks/task-0001.error")),
                "the worker writes .error");
    }

    @Test
    void mapTolerantReturnsPerItemFailuresForAWholeTaskFailure() throws Exception {
        overrides.put("task-0000", (fake, arn, tid, env) -> {
            String sid = env.get("BURST_SESSION_ID");
            s3.putText(Session.taskKey(sid, tid), "{not json");
            try {
                WorkerTestAccess.runTask(s3, env.get("BURST_S3_BUCKET"), sid, tid);
            } catch (Throwable expected) {
                // the worker exits 1
            }
            fake.stop(arn, null, 1, "Essential container in task exited");
        });

        List<PartialResult<Integer>> out = assertTimeoutPreemptively(LIMIT, () ->
                Session.runSessionTolerant(new Config(), items(6), "e2e_double", Integer.class, threeWorkers()));

        assertEquals(6, out.size());
        assertFalse(out.get(0).isSuccess());
        assertFalse(out.get(1).isSuccess());
        assertTrue(out.get(0).error().startsWith("deserializing task: "), out.get(0).error());
        for (int i = 2; i < 6; i++) {
            assertEquals(PartialResult.success(i * 2), out.get(i));
        }
    }

    @Test
    void failedTaskWithoutErrorFileReportsTaskFailed() throws Exception {
        // A worker from kopi 0.2.0 writes status "failed" and no .error.
        overrides.put("task-0002", (fake, arn, tid, env) -> {
            s3.putText(Session.statusKey(env.get("BURST_SESSION_ID"), tid), "failed");
            fake.stop(arn, null, 1, "Essential container in task exited");
        });

        List<PartialResult<Integer>> out = assertTimeoutPreemptively(LIMIT, () ->
                Session.runSessionTolerant(new Config(), items(6), "e2e_double", Integer.class, threeWorkers()));

        assertEquals(PartialResult.failure("task failed"), out.get(4));
        assertEquals(PartialResult.failure("task failed"), out.get(5));
        assertTrue(out.get(3).isSuccess());
    }

    // ---------- #12: a worker that dies without a status ----------

    @Test
    void deadWorkerFailsItsChunkInsteadOfHanging() throws Exception {
        // task-0002's container is OOM-killed before it writes any status.
        overrides.put("task-0002", (fake, arn, tid, env) ->
                fake.stop(arn, "OutOfMemoryError: Container killed due to memory usage", 137,
                        "Essential container in task exited"));

        // No timeout: before the liveness check, this waited forever.
        PartialException e = assertThrows(PartialException.class, () -> assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(6), "e2e_double", Integer.class, threeWorkers())));

        String reason = "ECS task stopped: OutOfMemoryError: Container killed due to memory usage (exit 137)";
        assertEquals(java.util.Arrays.asList(null, null, null, null, reason, reason), e.getErrors());
        assertEquals(java.util.Arrays.asList(0, 2, 4, 6, null, null), e.getResults());
        assertTrue(s3.puts.stream().anyMatch(k -> k.endsWith("/tasks/task-0002.error")),
                "the client writes .error for the dead worker");
        assertTrue(ecs.lists.stream().allMatch(r -> r.family().startsWith("burst-jv-")
                        && "burst-cluster".equals(r.cluster())),
                "tasks are listed by the session's family in the configured cluster");
    }

    @Test
    void imagePullFailureReportsTheStoppedReason() throws Exception {
        overrides.put("task-0000", (fake, arn, tid, env) ->
                fake.stop(arn, null, null,
                        "CannotPullContainerError: pull image manifest has been retried 1 time(s)"));

        List<PartialResult<Integer>> out = assertTimeoutPreemptively(LIMIT, () ->
                Session.runSessionTolerant(new Config(), items(3), "e2e_double", Integer.class, threeWorkers()));

        assertEquals(PartialResult.failure(
                "ECS task stopped: CannotPullContainerError: pull image manifest has been retried 1 time(s)"),
                out.get(0));
        assertEquals(PartialResult.success(2), out.get(1));
    }

    @Test
    void successfulSessionWritesNoErrorFiles() throws Exception {
        List<Integer> out = assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(3), "e2e_double", Integer.class, threeWorkers()));
        assertEquals(List.of(0, 2, 4), out);
        assertFalse(s3.puts.stream().anyMatch(k -> k.endsWith(".error")));
    }

    @Test
    void timeoutStillFiresForAWorkerThatHangs() {
        overrides.put("task-0001", (fake, arn, tid, env) ->
                s3.putText(Session.statusKey(env.get("BURST_SESSION_ID"), tid), "running"));

        KopiException e = assertThrows(KopiException.class, () -> assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(6), "e2e_double", Integer.class,
                        threeWorkers().timeout(1))));
        assertTrue(e.getMessage().startsWith("timeout waiting for session jv-"), e.getMessage());
    }

    @Test
    void withoutEcsPermissionsItFallsBackToStatusFilesAndTheTimeout() {
        ecs.denyList = true;
        overrides.put("task-0001", (fake, arn, tid, env) ->
                fake.stop(arn, "OutOfMemoryError", 137, "Essential container in task exited"));

        KopiException e = assertThrows(KopiException.class, () -> assertTimeoutPreemptively(LIMIT, () ->
                Session.runSession(new Config(), items(6), "e2e_double", Integer.class,
                        threeWorkers().timeout(1))));
        assertTrue(e.getMessage().startsWith("timeout waiting for session"), e.getMessage());
        assertFalse(ecs.lists.isEmpty(), "it tried ECS");
    }

    // ---------- #14: session language ----------

    @Test
    void javaSessionsAreRecordedAsJava() throws Exception {
        Session.runSession(new Config(), items(2), "e2e_double", Integer.class, threeWorkers());

        JsonNode m = manifest();
        assertTrue(m.get("session_id").asText().matches("jv-\\d{8}-[0-9a-f]{8}"), m.toString());
        assertEquals("java", m.get("language").asText());
        assertEquals("java", ecs.lastTaskDefinitionEnv().get("BURST_LANG"));
    }

    @Test
    void scalaSessionsAreRecordedAsScala() throws Exception {
        Session.runSession(new Config(), items(2), "e2e_double", Integer.class, threeWorkers(),
                SessionLanguage.SCALA);

        JsonNode m = manifest();
        assertTrue(m.get("session_id").asText().matches("sc-\\d{8}-[0-9a-f]{8}"), m.toString());
        assertEquals("scala", m.get("language").asText());
        assertEquals("scala", ecs.lastTaskDefinitionEnv().get("BURST_LANG"));
        assertTrue(ecs.registered.get(0).family().startsWith("burst-sc-"));
    }
}
