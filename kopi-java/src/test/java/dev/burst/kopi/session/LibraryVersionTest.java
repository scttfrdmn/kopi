package dev.burst.kopi.session;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LibraryVersionTest {

    @Test
    void manifestVersionIsTheBuildVersion() {
        // kopi-java/build.gradle passes project.version to the test JVM.
        String expected = System.getProperty("kopi.expectedVersion");
        assertNotNull(expected, "kopi.expectedVersion is set by the Gradle test task");
        assertEquals(expected, Session.libraryVersion());
    }
}
