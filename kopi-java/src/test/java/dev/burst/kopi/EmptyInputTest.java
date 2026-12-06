package dev.burst.kopi;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Empty input returns an empty list without reading the config or calling AWS.
 *
 * <p>{@code user.home} points at an empty directory, so there is no
 * {@code ~/.burst/config.json}: any config load fails, and nothing can reach AWS.
 */
class EmptyInputTest {

    @TempDir
    Path home;

    private String savedHome;

    @BeforeEach
    void emptyHome() {
        String envPath = System.getenv("BURST_CONFIG_PATH");
        assumeTrue(envPath == null || envPath.isBlank(),
                "BURST_CONFIG_PATH is set; this test needs the config to be absent");
        savedHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
    }

    @AfterEach
    void restoreHome() {
        if (savedHome != null) {
            System.setProperty("user.home", savedHome);
        }
    }

    @Test
    void mapReturnsEmptyForEmptyInput() throws Exception {
        List<Integer> results = Kopi.map("double", List.<Integer>of(), Integer.class,
                MapOptions.defaults().workers(4));
        assertTrue(results.isEmpty());
    }

    @Test
    void mapWithDefaultOptionsReturnsEmptyForEmptyInput() throws Exception {
        assertTrue(Kopi.map("double", List.<Integer>of(), Integer.class).isEmpty());
    }

    @Test
    void mapTolerantReturnsEmptyForEmptyInput() throws Exception {
        List<PartialResult<Integer>> results = Kopi.mapTolerant("double", List.<Integer>of(),
                Integer.class, MapOptions.defaults().workers(4));
        assertEquals(0, results.size());
    }

    @Test
    void mapTolerantWithDefaultOptionsReturnsEmptyForEmptyInput() throws Exception {
        assertTrue(Kopi.mapTolerant("double", List.<Integer>of(), Integer.class).isEmpty());
    }
}
