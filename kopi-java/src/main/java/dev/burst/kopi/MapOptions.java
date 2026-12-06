package dev.burst.kopi;

/**
 * Builder for configuring a burst map operation.
 *
 * All fields are optional. Unset fields (0, null, or {@code spot} never
 * called) fall back to the values in {@code ~/.burst/config.json}; a field
 * that is set overrides the config file.
 *
 * <pre>{@code
 * MapOptions opts = MapOptions.defaults()
 *     .workers(20)
 *     .cpu(2)
 *     .memoryGb(4)
 *     .spot(true);
 * }</pre>
 */
public class MapOptions {

    private int workers;
    private int cpu;
    private int memoryGb;
    private String backend;
    private Boolean spot; // null: unset, use the config's "spot"
    private double maxCost;
    private int timeoutSeconds;
    private String region;
    private String arch = "amd64";

    private MapOptions() {}

    /** Creates a new {@code MapOptions} with all fields unset (use config defaults). */
    public static MapOptions defaults() {
        return new MapOptions();
    }

    /** Number of ECS workers to launch. */
    public MapOptions workers(int n) {
        this.workers = n;
        return this;
    }

    /** vCPUs per worker (valid Fargate values: 0.25, 0.5, 1, 2, 4, 8, 16). */
    public MapOptions cpu(int cpu) {
        this.cpu = cpu;
        return this;
    }

    /** Memory in GB per worker. */
    public MapOptions memoryGb(int gb) {
        this.memoryGb = gb;
        return this;
    }

    /**
     * Compute backend recorded in the session manifest ({@code "fargate"} by
     * default). Workers always run on Fargate; there is no EC2 backend in the
     * burst family yet, so {@code "ec2"} only changes the manifest.
     */
    public MapOptions backend(String backend) {
        this.backend = backend;
        return this;
    }

    /**
     * {@code true}: use Fargate Spot for lower cost (with possible
     * interruption). {@code false}: on-demand Fargate, even if the config file
     * has {@code "spot": true}. Not calling it uses the config's {@code spot}.
     */
    public MapOptions spot(boolean spot) {
        this.spot = spot;
        return this;
    }

    /** Maximum cost ceiling in USD/hr. Throws {@link KopiException} if exceeded. */
    public MapOptions maxCost(double usd) {
        this.maxCost = usd;
        return this;
    }

    /** Timeout in seconds for waiting on results. 0 means unlimited. */
    public MapOptions timeout(int seconds) {
        this.timeoutSeconds = seconds;
        return this;
    }

    /** Override the AWS region from config. */
    public MapOptions region(String region) {
        this.region = region;
        return this;
    }

    /** CPU architecture for Fargate workers: {@code "amd64"} (default) or {@code "arm64"} (Graviton). */
    public MapOptions arch(String arch) {
        this.arch = arch;
        return this;
    }

    // --- getters ---

    public int getWorkers() { return workers; }
    public int getCpu() { return cpu; }
    public int getMemoryGb() { return memoryGb; }
    public String getBackend() { return backend; }
    /** {@code true} only if {@code spot(true)} was called. */
    public boolean isSpot() { return Boolean.TRUE.equals(spot); }
    /** The {@code spot} override, or {@code null} if {@code spot} was not called. */
    public Boolean getSpot() { return spot; }
    public double getMaxCost() { return maxCost; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public String getRegion() { return region; }
    public String getArch() { return arch; }
}
