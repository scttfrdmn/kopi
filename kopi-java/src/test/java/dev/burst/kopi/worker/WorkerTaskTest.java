package dev.burst.kopi.worker;

import dev.burst.kopi.registry.FunctionRegistry;
import dev.burst.kopi.serialize.ResultPayload;
import dev.burst.kopi.serialize.TaskPayload;
import dev.burst.kopi.session.FakeS3;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.IntNode;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Worker.runTask against an in-memory S3. */
class WorkerTaskTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SID = "jv-20261206-0a1b2c3d";
    private static final String TID = "task-0000";
    private static final String PREFIX = "sessions/" + SID + "/tasks/" + TID;

    private FakeS3 s3;

    @BeforeAll
    static void register() {
        FunctionRegistry.register("worker_task_double", Integer.class, Integer.class, x -> x * 2);
        FunctionRegistry.register("worker_task_odd_fails", Integer.class, Integer.class, x -> {
            if (x % 2 != 0) throw new IllegalArgumentException("odd: " + x);
            return x;
        });
        FunctionRegistry.register("worker_task_overflow", Integer.class, Integer.class, x -> {
            throw new StackOverflowError();
        });
    }

    @BeforeEach
    void fake() {
        s3 = new FakeS3();
    }

    private void writeTask(String fn, int... items) throws Exception {
        List<JsonNode> nodes = new java.util.ArrayList<>();
        for (int i : items) nodes.add(IntNode.valueOf(i));
        s3.putText(PREFIX + ".task", MAPPER.writeValueAsString(new TaskPayload(nodes, fn, 0)));
    }

    @Test
    void successWritesResultAndDone() throws Exception {
        writeTask("worker_task_double", 1, 2);

        Worker.runTask(s3, "bucket", SID, TID);

        assertEquals("done", s3.text(PREFIX + ".status"));
        ResultPayload r = MAPPER.readValue(s3.text(PREFIX + ".result"), ResultPayload.class);
        assertEquals(2, r.getResults().get(0).asInt());
        assertEquals(4, r.getResults().get(1).asInt());
        assertFalse(s3.has(PREFIX + ".error"));
    }

    @Test
    void itemFailureWritesPartialAndNoErrorFile() throws Exception {
        writeTask("worker_task_odd_fails", 1, 2);

        Worker.runTask(s3, "bucket", SID, TID);

        assertEquals("partial", s3.text(PREFIX + ".status"));
        assertFalse(s3.has(PREFIX + ".error"), ".error is for whole-task failures only");
    }

    @Test
    void unparseableTaskWritesErrorAndFailed() {
        s3.putText(PREFIX + ".task", "{not json");

        Exception e = assertThrows(Exception.class, () -> Worker.runTask(s3, "bucket", SID, TID));

        assertEquals("failed", s3.text(PREFIX + ".status"));
        assertEquals(e.getMessage(), s3.text(PREFIX + ".error"));
        assertTrue(e.getMessage().startsWith("deserializing task: "), e.getMessage());
    }

    @Test
    void missingTaskFileWritesErrorAndFailed() {
        Exception e = assertThrows(Exception.class, () -> Worker.runTask(s3, "bucket", SID, TID));

        assertEquals("failed", s3.text(PREFIX + ".status"));
        assertTrue(s3.text(PREFIX + ".error").startsWith("downloading task " + PREFIX + ".task: "),
                s3.text(PREFIX + ".error"));
        assertEquals(e.getMessage(), s3.text(PREFIX + ".error"));
    }

    @Test
    void errorThrownByTheFunctionFailsTheTaskInsteadOfLeavingItRunning() throws Exception {
        writeTask("worker_task_overflow", 1);

        assertThrows(StackOverflowError.class, () -> Worker.runTask(s3, "bucket", SID, TID));

        assertEquals("failed", s3.text(PREFIX + ".status"));
        assertEquals("java.lang.StackOverflowError", s3.text(PREFIX + ".error"));
    }
}
