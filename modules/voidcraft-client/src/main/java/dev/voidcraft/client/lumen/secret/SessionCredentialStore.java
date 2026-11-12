package dev.voidcraft.client.lumen.secret;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keys kept in memory for this run of the game only (ADR-0136 D10): what a player gets when their machine has no
 * credential store the game can use. Nothing is written anywhere, so the key is asked for again next time.
 */
public final class SessionCredentialStore implements CredentialStore {

    private final Map<String, String> secrets = new ConcurrentHashMap<>();

    @Override
    public Optional<String> read(String account) {
        return Optional.ofNullable(secrets.get(Secrets.account(account)));
    }

    @Override
    public boolean write(String account, String secret) {
        secrets.put(Secrets.account(account), Secrets.secret(secret));
        return true;
    }

    @Override
    public boolean delete(String account) {
        secrets.remove(Secrets.account(account));
        return true;
    }

    @Override
    public String describe() {
        return "this session only: forgotten when the game closes";
    }

    @Override
    public String toString() {
        return "SessionCredentialStore[" + secrets.size() + " accounts]";
    }
}
