package dev.burst.kopi.worker;

import software.amazon.awssdk.services.s3.S3AsyncClient;

/** Lets tests in other packages run a worker task in-process against a fake S3. */
public final class WorkerTestAccess {

    private WorkerTestAccess() {}

    public static void runTask(S3AsyncClient s3, String bucket, String sessionId, String taskId)
            throws Exception {
        Worker.runTask(s3, bucket, sessionId, taskId);
    }
}
