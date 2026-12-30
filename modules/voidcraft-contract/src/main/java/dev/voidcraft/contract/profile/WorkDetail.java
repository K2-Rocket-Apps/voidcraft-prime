package dev.voidcraft.contract.profile;

import java.util.List;

/** One interval. Ship ids are profiler-local aliases and never simulation identifiers. */
public record WorkDetail(ProfilePage view, int selector, int page, int pages, int ticks, int shipCount,
        int wallUs, int cpuUs, int gcUs, int shipsUs, int sharedUs, int outsideUs, int otherUs, int overflowUs,
        int selectionUs, int solves, List<Row> rows) {
    public static final int LIMIT = 12;

    public WorkDetail {
        rows = List.copyOf(rows);
        if (selectionUs < 0 || solves < 0 || solves > ticks || rows.size() > LIMIT
                || view == null || view == ProfilePage.OFF || view == ProfilePage.SUMMARY
                || selector < 0 || pages < 1 || pages > 22 || page < 0 || page >= pages
                || ticks < 0 || shipCount < 0 || shipCount > 256 || wallUs < 0 || cpuUs < -1 || gcUs < 0
                || shipsUs < 0 || sharedUs < 0 || outsideUs < 0 || otherUs < 0 || overflowUs < 0) {
            throw new IllegalArgumentException("invalid timing page");
        }
    }

    public record Row(int id, int meanUs, int peakUs, int active, int calls, int phases) {
        public Row {
            if (id < 0 || meanUs < 0 || peakUs < meanUs || active < 0 || calls < 0
                    || phases < 0 || phases > 2047) {
                throw new IllegalArgumentException("invalid timing row");
            }
        }
    }
}
