package dev.burst.kopi.session;

import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;

import software.amazon.awssdk.core.async.AsyncRequestBody;
import software.amazon.awssdk.core.async.AsyncResponseTransformer;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** In-memory S3 for the operations kopi uses. Keys ignore the bucket name. */
public final class FakeS3 implements S3AsyncClient {

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    /** Every key written, in order (manifests are written more than once). */
    public final List<String> puts = new CopyOnWriteArrayList<>();
    public final List<String> deletes = new CopyOnWriteArrayList<>();

    @Override
    public String serviceName() {
        return "s3";
    }

    @Override
    public void close() {}

    @Override
    public CompletableFuture<PutObjectResponse> putObject(PutObjectRequest req, AsyncRequestBody body) {
        return collect(body).thenApply(bytes -> {
            objects.put(req.key(), bytes);
            puts.add(req.key());
            return PutObjectResponse.builder().build();
        });
    }

    @Override
    public <T> CompletableFuture<T> getObject(
            GetObjectRequest req, AsyncResponseTransformer<GetObjectResponse, T> transformer) {
        byte[] data = objects.get(req.key());
        if (data == null) {
            return CompletableFuture.failedFuture(NoSuchKeyException.builder()
                    .message("The specified key does not exist: " + req.key())
                    .statusCode(404)
                    .build());
        }
        CompletableFuture<T> result = transformer.prepare();
        transformer.onResponse(GetObjectResponse.builder().contentLength((long) data.length).build());
        transformer.onStream(AsyncRequestBody.fromBytes(data));
        return result;
    }

    @Override
    public CompletableFuture<DeleteObjectResponse> deleteObject(DeleteObjectRequest req) {
        objects.remove(req.key());
        deletes.add(req.key());
        return CompletableFuture.completedFuture(DeleteObjectResponse.builder().build());
    }

    // ---------- test helpers ----------

    public boolean has(String key) {
        return objects.containsKey(key);
    }

    public String text(String key) {
        byte[] data = objects.get(key);
        return data == null ? null : new String(data, StandardCharsets.UTF_8);
    }

    public void putText(String key, String text) {
        objects.put(key, text.getBytes(StandardCharsets.UTF_8));
    }

    public List<String> keysWithSuffix(String suffix) {
        return objects.keySet().stream().filter(k -> k.endsWith(suffix)).sorted().collect(Collectors.toList());
    }

    private static CompletableFuture<byte[]> collect(Publisher<ByteBuffer> body) {
        CompletableFuture<byte[]> done = new CompletableFuture<>();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        body.subscribe(new Subscriber<ByteBuffer>() {
            @Override
            public void onSubscribe(Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer b) {
                byte[] chunk = new byte[b.remaining()];
                b.get(chunk);
                out.write(chunk, 0, chunk.length);
            }

            @Override
            public void onError(Throwable t) {
                done.completeExceptionally(t);
            }

            @Override
            public void onComplete() {
                done.complete(out.toByteArray());
            }
        });
        return done;
    }
}
