package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class NumbersTest {

    record Readout(double speed, double spin) { }

    record Snapshot(Map<Integer, List<Optional<Readout>>> bodies) { }

    private static Snapshot result(double speed, double spin) {
        return new Snapshot(Map.of(3, List.of(Optional.empty(), Optional.of(new Readout(speed, spin)))));
    }

    @Test
    void repeatChecksReadEveryValueAndReportTheFirstBrokenFieldInOrder() {
        for (int count = 0; count < 4; count++) {
            assertEquals(Optional.empty(), Numbers.firstBad(result(1, 2)));
            assertEquals(Optional.of("Snapshot.bodies: 3: Readout.spin: Infinity"),
                    Numbers.firstBad(result(3, Double.POSITIVE_INFINITY)));
            assertEquals(Optional.of("Snapshot.bodies: 3: Readout.speed: NaN"),
                    Numbers.firstBad(result(Double.NaN, Double.NEGATIVE_INFINITY)));
            assertEquals(Optional.empty(), Numbers.firstBad(result(4, 5)));
        }
    }
}
