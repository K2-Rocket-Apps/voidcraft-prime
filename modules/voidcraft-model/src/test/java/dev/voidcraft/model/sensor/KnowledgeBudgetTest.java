package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KnowledgeBudgetTest {

    /** ADR-0003's per-observer p95 budgets, in bytes per second, tier by tier. */
    private static final int[] TIER_P95_BYTES = {24 * 1024, 64 * 1024, 96 * 1024, 128 * 1024};

    /** ADR-0003 gives the sensor-knowledge replication class 5% of the per-observer budget. */
    private static final int SENSOR_SHARE_PERCENT = 5;

    @Test
    @DisplayName("every approved tier stays inside ADR-0003's 5% sensor-knowledge share")
    void withinAdr0003Share() {
        for (int index = 0; index < KnowledgeBudget.approved().size(); index++) {
            KnowledgeBudget budget = KnowledgeBudget.approved().get(index);
            int share = TIER_P95_BYTES[index] * SENSOR_SHARE_PERCENT / 100;
            assertTrue(budget.bytesPerSecond() <= share,
                    budget.tierId() + " claims " + budget.bytesPerSecond()
                            + " B/s of a " + share + " B/s share");
        }
    }

    @Test
    @DisplayName("a full contact set refreshes inside its own window at every tier")
    void refreshIsFeasible() {
        for (KnowledgeBudget budget : KnowledgeBudget.approved()) {
            long allowance = (long) budget.bytesPerSecond() * budget.refreshWindowSeconds();
            assertTrue(budget.fullCycleBytes() <= allowance,
                    budget.tierId() + " needs " + budget.fullCycleBytes() + " B to refresh but is"
                            + " allowed " + allowance + " B");
        }
    }

    @Test
    @DisplayName("contacts alone never fill the tier's whole ADR-0003 interest set")
    void contactsFitTheInterestSet() {
        for (KnowledgeBudget budget : KnowledgeBudget.approved()) {
            assertTrue(budget.maximumContacts() < budget.interestSetMaximum(),
                    budget.tierId() + " leaves no interest-set room for anything but contacts");
            assertTrue(budget.maximumDeepContacts() < budget.maximumContacts());
        }
    }

    @Test
    @DisplayName("the fleet tier's whole sensor egress stays under half the reference uplink")
    void fleetAggregate() {
        long fleetBytesPerSecond = KnowledgeBudget.FLEET.tierBytesPerSecond();
        // Aggregate Voidcraft egress may use half the reference uplink. This keeps the 250 Mbit/s
        // ADR-0003 assumed before the R710 (1,000 Mbit/s) was registered: the stricter bound.
        // Sensor knowledge is 5% of that, so this is a wide margin by design.
        long halfUplinkBytesPerSecond = 250L * 1000L * 1000L / 8L / 2L;
        assertTrue(fleetBytesPerSecond < halfUplinkBytesPerSecond / 20,
                "fleet sensor egress " + fleetBytesPerSecond + " B/s is not a 5% share");
    }

    @Test
    @DisplayName("a budget that cannot refresh its own contact set is refused, not tuned later")
    void infeasibleBudgetRefused() {
        // 256 contacts cannot be refreshed inside a 1,228 B/s share, however plausible each
        // number is alone. This is the pairing the first draft of these budgets actually got
        // wrong, and the constructor is what caught it.
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeBudget(
                "bad", 8, 256, 256, 8, KnowledgeBudget.CONTACT_BYTES,
                KnowledgeBudget.DEEP_CONTACT_BYTES, 1228, 8));
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeBudget(
                "bad", 8, 16, 20, 3, KnowledgeBudget.CONTACT_BYTES,
                KnowledgeBudget.DEEP_CONTACT_BYTES, 1228, 8));
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeBudget(
                "bad", 8, 256, 20, 32, KnowledgeBudget.CONTACT_BYTES,
                KnowledgeBudget.DEEP_CONTACT_BYTES, 1228, 8));
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeBudget(
                "bad", 8, 256, 20, 3, KnowledgeBudget.DEEP_CONTACT_BYTES,
                KnowledgeBudget.CONTACT_BYTES, 1228, 8));
    }

    @Test
    @DisplayName("the scale model: contacts times observers times fields is bounded per tier")
    void scaleModel() {
        for (KnowledgeBudget budget : KnowledgeBudget.approved()) {
            long worstCaseFieldEntries = 0L;
            for (KnowledgeField field : KnowledgeField.values()) {
                worstCaseFieldEntries += DisclosureMatrix.INSTANCE.row(field).maximumEntries();
            }
            long deepEntries = (long) budget.maximumDeepContacts() * worstCaseFieldEntries;
            long tierContacts = (long) budget.observers() * budget.maximumContacts();
            // The whole tier's contact population and the deepest observer's field population are
            // both bounded numbers rather than "however many the sensors find".
            assertTrue(tierContacts <= 8192L, budget.tierId() + " holds " + tierContacts);
            assertTrue(deepEntries <= 2048L, budget.tierId() + " deep entries " + deepEntries);
            assertEquals(budget.fullCycleBytes(),
                    (budget.maximumContacts() - budget.maximumDeepContacts())
                            * budget.contactUpdateBytes()
                            + budget.maximumDeepContacts() * budget.deepContactUpdateBytes());
        }
    }
}
