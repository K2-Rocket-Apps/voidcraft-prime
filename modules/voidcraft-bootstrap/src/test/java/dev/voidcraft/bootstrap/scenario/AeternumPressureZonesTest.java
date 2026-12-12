package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.block.BlockSample;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Closed-door blueprint census using production seal classification, excluding tiny void pockets. */
class AeternumPressureZonesTest {
    @Test
    void thirtyTwoToFortyEnclosedZones() {
        ShipworksBuild b = AeternumHull.build().hull();
        int nx = b.nx + 2;
        int ny = b.ny + 2;
        int nz = b.nz + 2;
        int plane = ny * nz;
        int n = nx * plane;
        byte[] visited = new byte[n];
        var seals = ProductionSealCatalog.create();
        b.ship.blocks().forEach((cell, block) -> {
            var substance = seals.classify(new BlockSample(cell, block.type(), true)).substance();
            if (substance != CellSubstance.AIR && substance != CellSubstance.VENT
                    && substance != CellSubstance.DOOR_OPEN && substance != CellSubstance.BREACH) {
                int index = (cell.x() - b.x0 + 1) * plane
                        + (cell.y() - b.y0 + 1) * nz + cell.z() - b.z0 + 1;
                visited[index] = 1;
            }
        });
        int[] queue = new int[n];
        List<Integer> zones = new ArrayList<>();
        for (int start = 0; start < n; start++) {
            if (visited[start] != 0) {
                continue;
            }
            int head = 0;
            int tail = enqueue(queue, visited, 0, start);
            boolean exterior = false;
            while (head < tail) {
                int index = queue[head++];
                int x = index / plane;
                int y = index / nz % ny;
                int z = index % nz;
                exterior |= x == 0 || y == 0 || z == 0 || x == nx - 1 || y == ny - 1 || z == nz - 1;
                if (x > 0) {
                    tail = enqueue(queue, visited, tail, index - plane);
                }
                if (x + 1 < nx) {
                    tail = enqueue(queue, visited, tail, index + plane);
                }
                if (y > 0) {
                    tail = enqueue(queue, visited, tail, index - nz);
                }
                if (y + 1 < ny) {
                    tail = enqueue(queue, visited, tail, index + nz);
                }
                if (z > 0) {
                    tail = enqueue(queue, visited, tail, index - 1);
                }
                if (z + 1 < nz) {
                    tail = enqueue(queue, visited, tail, index + 1);
                }
            }
            if (!exterior && tail >= 100) {
                zones.add(tail);
            }
        }
        System.out.println("Aeternum enclosed pressure volumes: " + zones);
        assertTrue(zones.size() >= 32 && zones.size() <= 40,
                "Expected 32-40 substantial sealed volumes, found " + zones.size() + ": " + zones);
    }

    private static int enqueue(int[] queue, byte[] visited, int tail, int index) {
        if (visited[index] == 0) {
            visited[index] = 1;
            queue[tail++] = index;
        }
        return tail;
    }
}
