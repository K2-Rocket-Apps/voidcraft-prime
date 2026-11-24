package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.space.BlockCell;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;

public final class Census {
    public static void main(String[] a) throws Exception {
        Map<String, Blueprint> ships = new LinkedHashMap<>();
        ships.put("endeavour", EndeavourHull.blueprint());
        ships.put("endeavour2", EndeavourTwoHull.blueprint());
        ships.put("endeavour3", EndeavourThreeHull.blueprint());
        ships.put("strake", StrakeHull.blueprint());
        ships.put("bastion", BastionHull.blueprint());
        for (var e : ships.entrySet()) {
            try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(Path.of("out", e.getKey() + ".tsv")))) {
                for (var b : e.getValue().blocks().entrySet()) {
                    BlockCell c = b.getKey();
                    w.println(c.x() + "\t" + c.y() + "\t" + c.z() + "\t" + b.getValue().type() + "\t"
                            + b.getValue().facing().map(Object::toString).orElse("-"));
                }
            }
            try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(Path.of("out", e.getKey() + ".rooms.tsv")))) {
                for (var r : e.getValue().rooms().entrySet()) {
                    BlockCell c = r.getKey();
                    w.println(c.x() + "\t" + c.y() + "\t" + c.z() + "\t" + r.getValue());
                }
            }
            System.out.println(e.getKey() + " " + e.getValue().size());
        }
    }
}
