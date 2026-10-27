package dev.voidcraft.client.lumen.secret;

import java.util.Optional;

/**
 * Where the player's cloud API keys are kept on their own machine (ADR-0136 D10): the operating system's own store,
 * or for the session only when it has none. A key never reaches the server, a packet, a log, a configuration file or
 * an exception message, and it is never put on a command line, where other users of the machine could read it from
 * the process list: every store that runs a tool gives it the secret on standard input.
 *
 * <p>Accounts are short ids naming a provider, such as {@code gemini} or {@code openrouter}: lower-case letters,
 * digits, dashes and underscores, at most 32. A secret is 1 to 2,048 printable ASCII characters, which every API key
 * is; the limit keeps each store's own parser (one line for macOS's {@code security}) unambiguous.
 */
public interface CredentialStore {

    /** The service name every OS store files Lumen's keys under. */
    String SERVICE = "voidcraft-lumen";

    /**
     * @param account a provider id
     * @return its secret, when one is stored and could be read
     */
    Optional<String> read(String account);

    /**
     * Stores a secret, replacing any earlier one for the account.
     *
     * @param account a provider id
     * @param secret the secret
     * @return whether it is now stored
     */
    boolean write(String account, String secret);

    /**
     * Removes an account's secret.
     *
     * @param account a provider id
     * @return whether the store now holds none for it (also when it held none before)
     */
    boolean delete(String account);

    /** @return what the settings screen says keys are kept in; never a secret */
    String describe();
}
