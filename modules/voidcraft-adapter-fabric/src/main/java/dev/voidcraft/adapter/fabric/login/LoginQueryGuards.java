package dev.voidcraft.adapter.fabric.login;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Keeps each login pending from query start through server-thread validation. */
final class LoginQueryGuards<K> {
    private final ConcurrentMap<K, CompletableFuture<Void>> pending = new ConcurrentHashMap<>();

    CompletableFuture<Void> begin(K connection) {
        CompletableFuture<Void> future = new CompletableFuture<>();
        if (pending.putIfAbsent(connection, future) != null) {
            throw new IllegalStateException("Login query already pending");
        }
        return future;
    }

    void finish(K connection, Runnable validation) {
        CompletableFuture<Void> future = pending.get(connection);
        if (future == null) {
            return;
        }
        try {
            validation.run();
            future.complete(null);
        } catch (Throwable failure) {
            future.completeExceptionally(failure);
            throw failure;
        } finally {
            pending.remove(connection, future);
        }
    }

    void cancel(K connection) {
        CompletableFuture<Void> future = pending.remove(connection);
        if (future != null) {
            future.cancel(false);
        }
    }
}
