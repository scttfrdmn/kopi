package dev.burst.kopi.session;

import software.amazon.awssdk.core.async.AsyncRequestBody;
import software.amazon.awssdk.core.async.AsyncResponseTransformer;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Small blocking helpers for the text objects of a session (status, error). */
final class S3Io {

    private S3Io() {}

    /** Reads {@code key} as trimmed UTF-8 text. */
    static String getText(S3AsyncClient s3, String bucket, String key) {
        return s3.getObject(
                GetObjectRequest.builder().bucket(bucket).key(key).build(),
                AsyncResponseTransformer.toBytes()
        ).join().asUtf8String().trim();
    }

    /** Writes {@code text} to {@code key} as UTF-8. */
    static void putText(S3AsyncClient s3, String bucket, String key, String text) {
        s3.putObject(
                PutObjectRequest.builder().bucket(bucket).key(key).build(),
                AsyncRequestBody.fromBytes(text.getBytes(StandardCharsets.UTF_8))
        ).join();
    }

    /** True if {@code t}, or the exception it wraps, says the object does not exist. */
    static boolean isNoSuchKey(Throwable t) {
        while ((t instanceof CompletionException || t instanceof ExecutionException)
                && t.getCause() != null) {
            t = t.getCause();
        }
        if (t instanceof NoSuchKeyException) return true;
        return t instanceof S3Exception s3e && s3e.statusCode() == 404;
    }
}
