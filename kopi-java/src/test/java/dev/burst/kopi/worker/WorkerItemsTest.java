package dev.burst.kopi.worker;

import dev.burst.kopi.registry.FunctionRegistry;
import dev.burst.kopi.serialize.ResultPayload;
import dev.burst.kopi.serialize.TaskPayload;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkerItemsTest {

    @BeforeAll
    static void register() {
        FunctionRegistry.register("worker_items_half", Integer.class, Integer.class, x -> {
            if (x % 2 != 0) throw new IllegalArgumentException("odd: " + x);
            return x / 2;
        });
        // What Scala's KopiScala.register throws for Left(null) and Left("").
        FunctionRegistry.register("worker_items_null_msg", Integer.class, Integer.class, x -> {
            throw new RuntimeException((String) null);
        });
        FunctionRegistry.register("worker_items_blank_msg", Integer.class, Integer.class, x -> {
            throw new IllegalStateException("  ");
        });
    }

    private static ResultPayload run(String fn, int... items) {
        List<JsonNode> nodes = new java.util.ArrayList<>();
        for (int i : items) nodes.add(IntNode.valueOf(i));
        return Worker.runItems(new TaskPayload(nodes, fn, 0));
    }

    @Test
    void successesHaveNullErrorsAndFailuresKeepTheirMessage() {
        ResultPayload p = run("worker_items_half", 2, 3, 4);

        assertEquals(1, p.getResults().get(0).asInt());
        assertTrue(p.getResults().get(1).isNull());
        assertEquals(2, p.getResults().get(2).asInt());
        assertNull(p.getErrors().get(0));
        assertEquals("odd: 3", p.getErrors().get(1));
        assertNull(p.getErrors().get(2));
    }

    @Test
    void exceptionWithNullMessageIsRecordedAsFailure() {
        ResultPayload p = run("worker_items_null_msg", 1);

        assertEquals("java.lang.RuntimeException (no message)", p.getErrors().get(0));
        assertTrue(p.getResults().get(0).isNull());
    }

    @Test
    void exceptionWithBlankMessageIsRecordedAsFailure() {
        ResultPayload p = run("worker_items_blank_msg", 1);

        assertEquals("java.lang.IllegalStateException (no message)", p.getErrors().get(0));
    }
}
