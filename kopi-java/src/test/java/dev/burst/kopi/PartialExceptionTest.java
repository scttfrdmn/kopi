package dev.burst.kopi;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PartialExceptionTest {

    @Test
    void acceptsNullEntriesAtFailedAndSuccessfulPositions() {
        // A partial failure always has null results where items failed and
        // null errors where they succeeded.
        PartialException e = new PartialException(
                Arrays.asList(10, null, 30),
                Arrays.asList(null, "odd: 1", null),
                1, 2);

        assertEquals(Arrays.asList(10, null, 30), e.getResults());
        assertEquals(Arrays.asList(null, "odd: 1", null), e.getErrors());
        assertEquals(1, e.getFailed());
        assertEquals(2, e.getSucceeded());
        assertEquals("burst map partially failed: 2 succeeded, 1 failed", e.getMessage());
    }

    @Test
    void listsAreUnmodifiableCopies() {
        List<Object> results = new ArrayList<>(Arrays.asList(null, 2));
        List<String> errors = new ArrayList<>(Arrays.asList("boom", null));
        PartialException e = new PartialException(results, errors, 1, 1);

        results.set(1, 99);
        errors.set(0, "changed");
        assertEquals(Arrays.asList(null, 2), e.getResults());
        assertEquals(Arrays.asList("boom", null), e.getErrors());

        assertThrows(UnsupportedOperationException.class, () -> e.getResults().add(3));
        assertThrows(UnsupportedOperationException.class, () -> e.getErrors().add("x"));
    }
}
