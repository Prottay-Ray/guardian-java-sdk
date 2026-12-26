package io.github.prottayray.guardian.core.internal.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.zip.GZIPInputStream;
import org.jspecify.annotations.Nullable;

/** Receives a body up to a size, so that a wrong answer cannot fill the memory of the application. */
final class LimitedBody implements BodySubscriber<byte[]> {

    /** Far more than 100 versions need, which have about 0.3 MB. */
    static final int MAX_SIZE = 64 * 1024 * 1024;

    private final BodySubscriber<byte[]> all = HttpResponse.BodySubscribers.ofByteArray();
    private Flow.@Nullable Subscription subscription;
    private long size;

    @Override
    public CompletionStage<byte[]> getBody() {
        return all.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription newSubscription) {
        subscription = newSubscription;
        all.onSubscribe(newSubscription);
    }

    @Override
    public void onNext(List<ByteBuffer> part) {
        for (ByteBuffer buffer : part) {
            size += buffer.remaining();
        }
        if (size > MAX_SIZE && subscription != null) {
            subscription.cancel();
            all.onError(new IOException(tooLarge()));
        } else {
            all.onNext(part);
        }
    }

    @Override
    public void onError(Throwable problem) {
        all.onError(problem);
    }

    @Override
    public void onComplete() {
        all.onComplete();
    }

    /** A small packed body can become very large, so its limit is the same. */
    static byte[] unpack(byte[] packed) throws IOException {
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(packed))) {
            byte[] unpacked = input.readNBytes(MAX_SIZE + 1);
            if (unpacked.length > MAX_SIZE) {
                throw new IOException(tooLarge());
            }
            return unpacked;
        }
    }

    private static String tooLarge() {
        return "the answer has more than " + MAX_SIZE + " bytes";
    }
}
