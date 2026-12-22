package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CrewExposureLedgerTest {

    private static final UUID ADA = new UUID(1L, 2L);
    private static final UUID BO = new UUID(3L, 4L);
    private final EnvironmentTuning tuning = EnvironmentTuning.defaults();

    @Test
    @DisplayName("every person aboard takes their own dose and their own hurt, after a one second warning")
    void everyoneAboardIsHurt() {
        CrewExposureLedger ledger = new CrewExposureLedger();
        assertEquals(0.0f, ledger.step(ADA, 2_500.0, 100, tuning));
        assertEquals(0.0f, ledger.step(BO, 2_500.0, 100, tuning));
        assertEquals(4.0f, ledger.step(ADA, 2_500.0, 120, tuning));
        assertEquals(4.0f, ledger.step(BO, 2_500.0, 120, tuning));
        assertEquals(0.0f, ledger.step(ADA, 2_500.0, 121, tuning));
    }

    @Test
    @DisplayName("dose follows the person ashore, heals there, and a new body starts clean")
    void doseBelongsToThePerson() {
        CrewExposureLedger ledger = new CrewExposureLedger();
        ledger.step(ADA, 2_000.0, 0, tuning);
        ledger.step(ADA, 2_000.0, 20, tuning);
        assertEquals(2_000L, ledger.dose(ADA).accumulatedNanoGray());
        assertEquals(0L, ledger.dose(BO).accumulatedNanoGray());
        assertEquals(0.0f, ledger.step(ADA, 0.0, 40, tuning));
        assertEquals(CrewDoseMath.advance(new CrewDoseState(2_000L), 0.0, 1.0, tuning), ledger.dose(ADA));
        ledger.forget(ADA);
        assertEquals(CrewDoseState.NONE, ledger.dose(ADA));
    }

    @Test
    @DisplayName("a long gap between steps, an offline player, is not integrated as exposure")
    void gapsAreNotExposure() {
        CrewExposureLedger ledger = new CrewExposureLedger();
        ledger.step(ADA, 1_000.0, 0, tuning);
        ledger.step(ADA, 1_000.0, 1_000_000, tuning);
        assertEquals(1_000L, ledger.dose(ADA).accumulatedNanoGray());
    }

    @Test
    @DisplayName("stepped every tick, a faint rate adds what it should and an old dose still heals")
    void everyTickStepsDoNotRound() {
        CrewExposureLedger ledger = new CrewExposureLedger();
        for (int tick = 0; tick <= 2_000; tick++) {
            ledger.step(ADA, 12.0, tick, tuning);
        }
        // 100 s at 12 nGy/s, healing meanwhile: r * tau * (1 - e^(-t/tau)), tau = 1200 s / ln 2.
        assertEquals(1_166.0, ledger.dose(ADA).accumulatedNanoGray(), 5.0);
        ledger.restore(BO, new CrewDoseState(1_000L));
        for (int tick = 0; tick <= 24_000; tick++) {
            ledger.step(BO, 0.0, tick, tuning);
        }
        assertEquals(500.0, ledger.dose(BO).accumulatedNanoGray(), 5.0);
    }

    @Test
    @DisplayName("crew doses round-trip and a newer file is refused")
    void codec() {
        Map<UUID, CrewDoseState> doses = Map.of(ADA, new CrewDoseState(77L), BO, new CrewDoseState(5L));
        byte[] bytes = CrewDoseCodec.encode(doses);
        assertEquals(doses, CrewDoseCodec.decode(bytes));
        byte[] newer = bytes.clone();
        newer[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> CrewDoseCodec.decode(newer));
    }
}
