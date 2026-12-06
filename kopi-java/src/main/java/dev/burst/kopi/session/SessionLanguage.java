package dev.burst.kopi.session;

/**
 * The language a session is started from. It sets the session ID prefix, the
 * manifest's {@code language} and the workers' {@code BURST_LANG}.
 */
public enum SessionLanguage {

    /** Java: session IDs {@code jv-...}, language {@code "java"}. */
    JAVA("java"),

    /** Scala: session IDs {@code sc-...}, language {@code "scala"}. */
    SCALA("scala");

    private final String id;

    SessionLanguage(String id) {
        this.id = id;
    }

    /** The manifest {@code language} and {@code BURST_LANG} value. */
    public String id() {
        return id;
    }

    /** A new session ID with this language's prefix. */
    public String newSessionId() {
        return this == SCALA ? SessionId.generateScala() : SessionId.generateJava();
    }
}
