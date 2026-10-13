package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.contract.seat.SeatPage;
import java.util.OptionalInt;

/**
 * Reads the Helm page of the occupant's own console words (ADR-0125 D5) by the Helm console's own word indices, so
 * the seat reads exactly what a Helm console's screen reads.
 */
public final class SeatHelmWords {

    private SeatHelmWords() {
    }

    /** @return the throttle lever in permille, empty before the server has sent the Helm page */
    public static OptionalInt throttlePermille() {
        return word(BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE);
    }

    /** @return the packed power distribution word, empty before the server has sent the Helm page */
    public static OptionalInt powerWord() {
        return word(BridgeStationBlockEntity.HELM_IDX_POWER);
    }

    /** @return whether the seat holds the flight token, empty before the Helm page has arrived */
    public static OptionalInt tokenHeld() {
        return word(BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD);
    }

    /**
     * @param index a Helm status word's index
     * @return its value, empty when the Helm page is absent
     */
    public static OptionalInt word(int index) {
        return SeatClientState.status()
                .flatMap(status -> status.words(SeatPage.HELM))
                .filter(words -> index >= 0 && index < words.length && words[BridgeStationBlockEntity.IDX_PRESENT] != 0)
                .map(words -> OptionalInt.of(words[index]))
                .orElse(OptionalInt.empty());
    }
}
