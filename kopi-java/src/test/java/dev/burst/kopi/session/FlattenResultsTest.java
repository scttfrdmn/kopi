package dev.burst.kopi.session;

import dev.burst.kopi.PartialException;
import dev.burst.kopi.serialize.ResultPayload;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.NullNode;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FlattenResultsTest {

    private static ResultPayload payload(List<JsonNode> results, List<String> errors) {
        return new ResultPayload(results, errors);
    }

    @Test
    void allSucceededReturnsResultsInOrder() throws Exception {
        List<ResultPayload> payloads = List.of(
                payload(List.of(IntNode.valueOf(0), IntNode.valueOf(2)), Arrays.asList(null, null)),
                payload(List.of(IntNode.valueOf(4)), Arrays.asList((String) null)));

        assertEquals(List.of(0, 2, 4), Session.flattenResults(payloads, Integer.class));
    }

    @Test
    void itemFailureThrowsPartialExceptionWithResultsAtOriginalPositions() {
        // Chunk 0: item 0 ok, item 1 failed. Chunk 1: item 2 ok.
        List<ResultPayload> payloads = List.of(
                payload(Arrays.asList(IntNode.valueOf(0), NullNode.getInstance()),
                        Arrays.asList(null, "odd: 1")),
                payload(List.of(IntNode.valueOf(4)), Arrays.asList((String) null)));

        PartialException e = assertThrows(PartialException.class,
                () -> Session.flattenResults(payloads, Integer.class));

        assertEquals(Arrays.asList(0, null, 4), e.getResults());
        assertEquals(Arrays.asList(null, "odd: 1", null), e.getErrors());
        assertEquals(1, e.getFailed());
        assertEquals(2, e.getSucceeded());
    }
}
