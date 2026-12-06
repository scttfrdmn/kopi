package dev.burst.kopi.session;

import dev.burst.kopi.MapOptions;
import dev.burst.kopi.config.Config;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Per-call options override the config file (contract: Configuration). */
class ResolveSpotTest {

    private static Config config(boolean spot) throws Exception {
        return new ObjectMapper().readValue("{\"spot\": " + spot + "}", Config.class);
    }

    @Test
    void unsetFallsBackToTheConfig() throws Exception {
        assertTrue(Session.resolveSpot(MapOptions.defaults(), config(true)));
        assertFalse(Session.resolveSpot(MapOptions.defaults(), config(false)));
    }

    @Test
    void spotTrueOverridesConfigFalse() throws Exception {
        assertTrue(Session.resolveSpot(MapOptions.defaults().spot(true), config(false)));
    }

    @Test
    void spotFalseOverridesConfigTrue() throws Exception {
        assertFalse(Session.resolveSpot(MapOptions.defaults().spot(false), config(true)));
    }

    @Test
    void gettersReportWhatWasSet() {
        assertNull(MapOptions.defaults().getSpot());
        assertFalse(MapOptions.defaults().isSpot());
        assertEquals(Boolean.FALSE, MapOptions.defaults().spot(false).getSpot());
        assertTrue(MapOptions.defaults().spot(true).isSpot());
    }
}
