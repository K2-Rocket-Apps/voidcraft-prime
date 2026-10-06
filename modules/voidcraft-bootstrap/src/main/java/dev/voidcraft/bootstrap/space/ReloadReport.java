package dev.voidcraft.bootstrap.space;

import dev.voidcraft.domain.content.ContentCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the reload command prints about refusals.
 *
 * <p>The server log names every refusal; the command's reply is chat, which a 1 MiB file with fifteen
 * thousand mistakes would flood, so it shows the first few and says how many more the log holds.
 */
final class ReloadReport {

    /** The most refusal lines a command reply shows. */
    static final int MAX_REFUSAL_LINES = 20;

    private ReloadReport() {
    }

    /**
     * @param refusals everything the catalog refused
     * @param max the most lines to show
     * @return one line per refusal up to {@code max}, then one line counting the rest
     */
    static List<String> refusalLines(List<ContentCatalog.Refusal> refusals, int max) {
        List<String> lines = new ArrayList<>();
        for (ContentCatalog.Refusal refusal : refusals.subList(0, Math.min(max, refusals.size()))) {
            lines.add(String.format(Locale.ROOT, "refused %s %s: %s: %s", refusal.kind(), refusal.key(),
                    refusal.code(), refusal.detail()));
        }
        if (refusals.size() > max) {
            lines.add((refusals.size() - max) + " more refused; see the server log for every one");
        }
        return lines;
    }
}
