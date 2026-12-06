package dev.burst.kopi.session;

import dev.burst.kopi.PartialResult;
import dev.burst.kopi.serialize.ResultPayload;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.NullNode;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Results written by 0.2.0 workers can carry "" as an item's error. */
class BlankErrorTest {

    private static final List<ResultPayload> PAYLOADS = List.of(new ResultPayload(
            Arrays.<JsonNode>asList(IntNode.valueOf(7), NullNode.getInstance(), NullNode.getInstance()),
            Arrays.asList(null, "", "boom")));

    @Test
    void blankErrorIsAFailureInMapTolerant() throws Exception {
        List<PartialResult<Integer>> out = Session.flattenResultsTolerant(PAYLOADS, int.class);

        assertTrue(out.get(0).isSuccess());
        assertEquals(7, out.get(0).value());
        assertFalse(out.get(1).isSuccess(), "a blank error must not count as success");
        assertEquals("item failed with an empty error message", out.get(1).error());
        assertEquals("boom", out.get(2).error());
    }

    @Test
    void itemErrorNormalizesEntries() {
        List<String> errors = Arrays.asList(null, "", "   ", "boom");

        assertNull(Session.itemError(errors, 0));
        assertEquals("item failed with an empty error message", Session.itemError(errors, 1));
        assertEquals("item failed with an empty error message", Session.itemError(errors, 2));
        assertEquals("boom", Session.itemError(errors, 3));
        assertNull(Session.itemError(errors, 4), "missing entries mean success");
        assertNull(Session.itemError(null, 0), "no errors list means success");
    }
}
