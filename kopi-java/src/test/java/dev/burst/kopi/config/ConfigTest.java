package dev.burst.kopi.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ConfigTest {

    @TempDir
    Path dir;

    private Path write(String json) throws IOException {
        Path p = dir.resolve("config.json");
        Files.writeString(p, json);
        return p;
    }

    @Test
    void unknownKeysAreIgnored() throws Exception {
        // burst-core can add keys at any time; kopi must not break on them.
        Config cfg = Config.load(write("""
                {
                  "region": "us-east-1",
                  "s3_bucket": "burst-123456789012-us-east-1",
                  "ecs_cluster": "burst-cluster",
                  "default_workers": 7,
                  "some_future_key": {"nested": [1, 2, 3]},
                  "another_new_flag": true
                }
                """));

        assertEquals("us-east-1", cfg.getRegion());
        assertEquals("burst-123456789012-us-east-1", cfg.getS3Bucket());
        assertEquals(7, cfg.getDefaultWorkers());
    }

    @Test
    void contractExampleLoadsWithNullLimits() throws Exception {
        // The config example in burst-core's ARCHITECTURE.md.
        Config cfg = Config.load(write("""
                {
                  "region": "us-east-1",
                  "s3_bucket": "burst-123456789012-us-east-1",
                  "ecs_cluster": "burst-cluster",
                  "ecr_base_uri": "123456789012.dkr.ecr.us-east-1.amazonaws.com",
                  "execution_role_arn": "arn:aws:iam::123456789012:role/burst-execution-role",
                  "task_role_arn": "arn:aws:iam::123456789012:role/burst-task-role",
                  "default_cpu": 2,
                  "default_memory_gb": 4,
                  "default_workers": 10,
                  "max_cost_per_job": null,
                  "cost_alert_threshold": null,
                  "backend": "fargate",
                  "spot": false
                }
                """));

        assertEquals(0.0, cfg.getMaxCostPerJob(), "null means no limit");
        assertEquals(0.0, cfg.getCostAlertThreshold(), "null means no alert");
        assertEquals("123456789012.dkr.ecr.us-east-1.amazonaws.com", cfg.getEcrBaseUri());
        assertEquals(2, cfg.getDefaultCpu());
        assertFalse(cfg.isSpot());
    }

    @Test
    void missingFileExplainsHowToCreateIt() {
        IOException e = assertThrows(IOException.class, () -> Config.load(dir.resolve("absent.json")));
        assertTrue(e.getMessage().contains("burst-core setup"), e.getMessage());
    }
}
