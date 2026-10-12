package dev.voidcraft.bootstrap.space;

import dev.voidcraft.domain.content.ContentCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the reload command prints.
 *
 * <p>The server log names every drop and every refusal; the command's reply is chat, which a 1 MiB file
 * with fifteen thousand mistakes would flood, so each list shows the first few and says how many more the
 * log holds. Text that came from the operator's file is escaped, so a key with a newline in it cannot
 * forge a line.
 */
final class ReloadReport {

    /** The most lines a command reply shows from any one list. */
    static final int MAX_REFUSAL_LINES = 20;

    private ReloadReport() {
    }

    /**
     * The whole reply to a reload.
     *
     * @param applied whether the new content was swapped in
     * @param fileNotes what the parser dropped or warned about, as the log shows it
     * @param refusals everything the catalog refused
     * @param status the content status line to end with
     * @return the verdict, what the file lost, what the catalog refused, then the status
     */
    static List<String> reply(boolean applied, List<String> fileNotes, List<ContentCatalog.Refusal> refusals,
            String status) {
        List<String> lines = new ArrayList<>();
        lines.add(applied
                ? "content reloaded"
                : "content NOT applied: nothing it declared was admitted; the previous content stays");
        List<String> notes = new ArrayList<>();
        for (String note : fileNotes) {
            notes.add("file: " + LogText.safe(note));
        }
        lines.addAll(capped(notes, MAX_REFUSAL_LINES, "more notes about the file"));
        lines.addAll(refusalLines(refusals, MAX_REFUSAL_LINES));
        lines.add(status);
        return lines;
    }

    /**
     * @param refusals everything the catalog refused
     * @param max the most lines to show
     * @return one line per refusal up to {@code max}, then one line counting the rest
     */
    static List<String> refusalLines(List<ContentCatalog.Refusal> refusals, int max) {
        List<String> lines = new ArrayList<>();
        for (ContentCatalog.Refusal refusal : refusals) {
            lines.add(LogText.safe(String.format(Locale.ROOT, "refused %s %s: %s: %s", refusal.kind(),
                    refusal.key(), refusal.code(), refusal.detail())));
        }
        return capped(lines, max, "more refused");
    }

    private static List<String> capped(List<String> lines, int max, String what) {
        if (lines.size() <= max) {
            return lines;
        }
        List<String> shown = new ArrayList<>(lines.subList(0, max));
        shown.add((lines.size() - max) + " " + what + "; see the server log for every one");
        return shown;
    }
}
