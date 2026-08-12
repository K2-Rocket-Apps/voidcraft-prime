package dev.voidcraft.buildtools.format;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Whitespace and encoding gate for the files this repository authors.
 *
 * <p>It is deliberately small and dependency-free. ADR-0001 pins and checksums
 * every artifact the build resolves, and a formatter plugin would add a
 * meaningful amount of third-party surface to that graph in exchange for
 * enforcing rules that fit in one file. The rules here are the ones whose
 * violation actually costs something: a CRLF line ending already broke this
 * repository's own {@code gradlew}, and a missing final newline or trailing
 * space turns an unrelated diff into noise.</p>
 *
 * <p>This is not a code formatter and does not try to be one. It says nothing
 * about brace placement, import order, or wrapping style.</p>
 */
public final class FormatCheck {

    public record Finding(String path, int line, String code, String detail) {

        String render() {
            return path + ":" + line + ": " + code + (detail.isEmpty() ? "" : " " + detail);
        }
    }

    private static final int MAX_CODE_LINE_LENGTH = 120;

    /** Extensions this repository authors and therefore governs. */
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
            "java", "gradle", "json", "yml", "yaml", "sh", "properties", "md", "txt", "xml");

    /** Extensions where a column limit is a useful rule rather than an annoyance. */
    private static final Set<String> COLUMN_LIMITED_EXTENSIONS = Set.of("java", "gradle");

    /**
     * Extensions where a leading tab is a defect. Shell scripts are excluded
     * because a tab is significant inside a {@code <<-} here-document, and
     * Markdown because a tab can be meaningful indentation inside a list.
     */
    private static final Set<String> TAB_FORBIDDEN_EXTENSIONS = Set.of("java", "gradle", "json", "yml", "yaml", "xml");

    private FormatCheck() {
    }

    public static List<Finding> check(Path root, List<String> relativeRoots) throws IOException {
        List<Finding> findings = new ArrayList<>();
        for (String relativeRoot : relativeRoots) {
            Path start = root.resolve(relativeRoot);
            if (!Files.exists(start)) {
                continue;
            }
            List<Path> files;
            if (Files.isRegularFile(start)) {
                files = List.of(start);
            } else {
                try (Stream<Path> walk = Files.walk(start)) {
                    files = walk.filter(Files::isRegularFile)
                            .filter(path -> TEXT_EXTENSIONS.contains(extensionOf(path)))
                            .sorted()
                            .toList();
                }
            }
            for (Path file : files) {
                findings.addAll(checkFile(root, file));
            }
        }
        findings.sort(Comparator.comparing(Finding::path)
                .thenComparingInt(Finding::line)
                .thenComparing(Finding::code));
        return findings;
    }

    private static List<Finding> checkFile(Path root, Path file) throws IOException {
        String relative = root.relativize(file).toString().replace('\\', '/');
        String extension = extensionOf(file);
        byte[] bytes = Files.readAllBytes(file);

        List<Finding> findings = new ArrayList<>();
        String content;
        try {
            content = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException notText) {
            findings.add(new Finding(relative, 1, "NOT_UTF8", "file is not valid UTF-8"));
            return findings;
        }

        if (content.isEmpty()) {
            return findings;
        }
        // Written as an escape on purpose: a literal byte order mark here would be
        // an invisible character in the very file that exists to reject them.
        if (content.charAt(0) == '\uFEFF') {
            findings.add(new Finding(relative, 1, "BYTE_ORDER_MARK", "file starts with a byte order mark"));
        }
        if (content.indexOf('\r') >= 0) {
            int line = 1 + (int) content.chars().limit(content.indexOf('\r')).filter(c -> c == '\n').count();
            findings.add(new Finding(relative, line, "CRLF_LINE_ENDING", "file contains a carriage return"));
        }
        if (!content.endsWith("\n")) {
            findings.add(new Finding(relative, countLines(content), "MISSING_FINAL_NEWLINE",
                    "file does not end with a newline"));
        }

        String[] lines = content.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = stripCarriageReturn(lines[index]);
            int lineNumber = index + 1;
            if (index == lines.length - 1 && line.isEmpty()) {
                // The empty string after the final newline is not a line.
                continue;
            }
            if (!line.isEmpty() && Character.isWhitespace(line.charAt(line.length() - 1))) {
                findings.add(new Finding(relative, lineNumber, "TRAILING_WHITESPACE", ""));
            }
            if (TAB_FORBIDDEN_EXTENSIONS.contains(extension) && line.startsWith("\t")) {
                findings.add(new Finding(relative, lineNumber, "TAB_INDENTATION", ""));
            }
            if (COLUMN_LIMITED_EXTENSIONS.contains(extension) && line.length() > MAX_CODE_LINE_LENGTH) {
                findings.add(new Finding(relative, lineNumber, "LINE_TOO_LONG",
                        line.length() + " > " + MAX_CODE_LINE_LENGTH));
            }
        }
        return findings;
    }

    private static String stripCarriageReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static int countLines(String content) {
        return 1 + (int) content.chars().filter(c -> c == '\n').count();
    }

    private static String extensionOf(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static void main(String[] args) {
        try {
            System.exit(run(args));
        } catch (IllegalArgumentException usage) {
            System.err.println("format-check: " + usage.getMessage());
            System.exit(2);
        } catch (IOException | UncheckedIOException failure) {
            System.err.println("format-check: I/O failure: " + failure);
            System.exit(2);
        }
    }

    /** Package-private so the exit codes and report output CI depends on are tested. */
    static int run(String[] args) throws IOException {
        Path root = null;
        Path reportFile = null;
        List<String> paths = new ArrayList<>();
        for (int index = 0; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("option " + args[index] + " requires a value");
            }
            String value = args[index + 1];
            switch (args[index]) {
                case "--root" -> root = Path.of(value);
                case "--path" -> paths.add(value);
                case "--report" -> reportFile = Path.of(value);
                default -> throw new IllegalArgumentException("unknown option " + args[index]);
            }
        }
        if (root == null) {
            throw new IllegalArgumentException("missing required option --root");
        }
        if (paths.isEmpty()) {
            throw new IllegalArgumentException("at least one --path is required");
        }

        List<Finding> findings = check(root, paths);

        List<String> report = new ArrayList<>();
        report.add("# format-check report");
        report.add("root: " + root);
        report.add("paths: " + String.join(", ", paths));
        report.add("findings: " + findings.size());
        report.add("");
        findings.forEach(finding -> report.add(finding.render()));
        while (!report.isEmpty() && report.get(report.size() - 1).isEmpty()) {
            report.remove(report.size() - 1);
        }
        String rendered = String.join(System.lineSeparator(), report) + System.lineSeparator();
        System.out.print(rendered);
        if (reportFile != null) {
            if (reportFile.getParent() != null) {
                Files.createDirectories(reportFile.getParent());
            }
            Files.writeString(reportFile, rendered, StandardCharsets.UTF_8);
        }

        if (findings.isEmpty()) {
            System.out.println("CLEAN: no formatting findings.");
            return 0;
        }
        return 1;
    }
}
