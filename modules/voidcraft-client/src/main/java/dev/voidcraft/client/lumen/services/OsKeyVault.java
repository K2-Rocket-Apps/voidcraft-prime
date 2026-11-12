package dev.voidcraft.client.lumen.services;

import dev.voidcraft.client.lumen.LumenServices;
import dev.voidcraft.client.lumen.secret.CredentialStore;
import java.util.Objects;
import java.util.Optional;

/**
 * API keys in the operating system's credential store, or for this session only (ADR-0136 D10), as Lumen's screens use
 * them. Every key is read when a request needs it; nothing here keeps one.
 */
public final class OsKeyVault implements LumenServices.KeyVault {

    private final CredentialStore store;

    /**
     * @param store the machine's credential store
     */
    public OsKeyVault(CredentialStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    @Override
    public boolean has(String account) {
        return store.read(account).filter(key -> !key.isBlank()).isPresent();
    }

    @Override
    public Optional<String> read(String account) {
        return store.read(account).filter(key -> !key.isBlank());
    }

    @Override
    public boolean write(String account, String secret) {
        return store.write(account, secret);
    }

    @Override
    public boolean delete(String account) {
        return store.delete(account);
    }

    @Override
    public String describe() {
        return store.describe();
    }
}
