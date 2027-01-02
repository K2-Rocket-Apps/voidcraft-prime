package dev.voidcraft.engine.lab;

import static dev.voidcraft.engine.lab.HandMadeRun.A;
import static dev.voidcraft.engine.lab.HandMadeRun.B;
import static dev.voidcraft.engine.lab.HandMadeRun.BACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.contact.EnergyLine;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Compare complete and incomplete accounts of the same joints. Cell damage stays at 200 MJ. */
class FracturePaymentTest {

    /**
     * Two equal 125 t boxes have 31,250 times the closing speed squared available in their centre frame.
     * After the crush all remaining cells and ejected material travel at the common speed.
     */
    private static HandMadeRun close(double cut) {
        double speed = Math.sqrt((200e6 + cut) / 31_250);
        double both = speed / 2;
        return new HandMadeRun(speed).move(A, -5, speed).step()
                .breakLayer(A, 4).breakLayer(B, 0)
                .spend(EnergyLine.CRUSHING, 200e6).throwOff(50_000, both)
                .spend(EnergyLine.TEARING, cut).move(A, -3, both).move(B, 0, both);
    }

    @Test
    void severingAFullPlaneCostsTwentyFiveJoints() {
        var unpaid = close(0).split(A, BACK, 0, 2).step().judge.finish();
        assertTrue(unpaid.has(Fault.Kind.UNPAID_DAMAGE), unpaid::text);
        var paid = close(40e6).split(A, BACK, 0, 2).step().judge.finish();
        assertEquals(List.of(), paid.faults(), paid::text);
        assertEquals(200e6, paid.damage(), 1);
    }

    @Test
    void detachingAnEdgeRowCostsTenJointsWithoutChargingForTheLooseCells() {
        var unpaid = close(0).chipOff(B, 4, 4, 40).step().judge.finish();
        assertTrue(unpaid.has(Fault.Kind.UNPAID_DAMAGE), unpaid::text);
        double both = Math.sqrt(216e6 / 31_250) / 2;
        var paid = close(16e6).chipOff(B, 4, 4, both).step().judge.finish();
        assertEquals(List.of(), paid.faults(), paid::text);
        assertEquals(55, paid.blocksLost());
        assertEquals(200e6, paid.damage(), 1);
    }
}
