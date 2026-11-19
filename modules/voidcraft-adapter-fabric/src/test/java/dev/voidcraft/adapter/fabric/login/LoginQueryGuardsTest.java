package dev.voidcraft.adapter.fabric.login;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LoginQueryGuardsTest {
    @Test
    void loginRemainsBlockedUntilValidationAndDisconnectFinish() throws Exception {
        LoginQueryGuards<Object> guards = new LoginQueryGuards<>();
        Object connection = new Object();
        var wait = guards.begin(connection);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread validation = new Thread(() -> guards.finish(connection, () -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        validation.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertFalse(wait.isDone());
        release.countDown();
        validation.join(5000);
        assertTrue(wait.isDone());
    }

    @Test
    void disconnectClearsTheGuard() {
        LoginQueryGuards<Object> guards = new LoginQueryGuards<>();
        Object connection = new Object();
        var wait = guards.begin(connection);
        guards.cancel(connection);
        assertTrue(wait.isDone());
    }
}
