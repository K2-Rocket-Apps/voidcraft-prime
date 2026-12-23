package dev.voidcraft.verification.issue2.boundary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One scanned {@code .java} or {@code .kt} source file.
 *
 * <p>Comments, string literals, character literals, and text blocks are removed
 * from the analysed code before references are extracted, and string literal
 * contents are collected separately. Issue #1's boundary check was a raw
 * substring scan; that form both misses a fully qualified call written without
 * an import and fails on a comment that merely names a forbidden package.</p>
 */
public final class SourceUnit {

    public enum Origin {
        IMPORT,
        QUALIFIED_NAME,
        /** A fully qualified call to a lowercase member, as Kotlin top-level functions are written. */
        QUALIFIED_CALL,
        /** A type named in a public or protected declaration, resolved through the file's imports. */
        PUBLIC_SIGNATURE,
        STRING_LITERAL,
        /** A package-looking token found in a non-source resource such as a mixin config. */
        RESOURCE
    }

    public record Reference(int line, String symbol, Origin origin) {
    }

    private static final Pattern JAVA_PACKAGE =
            Pattern.compile("^\\s*package\\s+([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)\\s*;?\\s*$");
    private static final Pattern IMPORT =
            Pattern.compile("^\\s*import\\s+(?:static\\s+)?([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*(?:\\.\\*)?)"
                    + "\\s*(?:;|as\\s+[\\w$]+\\s*)?\\s*$");
    private static final Pattern QUALIFIED =
            Pattern.compile("(?<![\\w$.])([a-z][\\w$]*(?:\\.[a-z][\\w$]*)+\\.[A-Z][\\w$]*)");
    /**
     * A fully qualified call whose final segment is lowercase. Valkyrien Skies
     * publishes a Kotlin API, and a Kotlin top-level or extension function
     * written without an import has no capitalised final segment, so the
     * type-shaped pattern above cannot see it.
     */
    private static final Pattern QUALIFIED_CALL =
            Pattern.compile("(?<![\\w$.])([a-z][\\w$]*(?:\\.[a-z][\\w$]*){2,})\\s*\\(");
    private static final Pattern LITERAL_LOOKS_QUALIFIED =
            Pattern.compile("^[a-z][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+$");
    private static final Pattern DECLARATION =
            Pattern.compile("^\\s*(?:@\\w+\\s+)*(public|protected)\\b.*");
    private static final Pattern IDENTIFIER = Pattern.compile("(?<![\\w$.])([A-Z][\\w$]*)");

    private final Path path;
    private final String relativePath;
    private final String declaredPackage;
    private final int declaredPackageLine;
    private final List<Reference> references;
    private final int lineCount;

    private SourceUnit(Path path,
                       String relativePath,
                       String declaredPackage,
                       int declaredPackageLine,
                       List<Reference> references,
                       int lineCount) {
        this.path = path;
        this.relativePath = relativePath;
        this.declaredPackage = declaredPackage;
        this.declaredPackageLine = declaredPackageLine;
        this.references = references;
        this.lineCount = lineCount;
    }

    public Path path() {
        return path;
    }

    public String relativePath() {
        return relativePath;
    }

    /** Empty when the file declares no package. */
    public String declaredPackage() {
        return declaredPackage;
    }

    /**
     * The class this file is named after. A file can hold a second top-level class; this scan takes it for the first,
     * and the compiled one has a file and a name of its own for the bytecode gate.
     */
    public String className() {
        String file = relativePath.substring(relativePath.lastIndexOf('/') + 1);
        String simple = file.substring(0, file.lastIndexOf('.'));
        return declaredPackage.isEmpty() ? simple : declaredPackage + "." + simple;
    }

    /** 1-based line of the package declaration, or 1 when there is none. */
    public int declaredPackageLine() {
        return declaredPackageLine;
    }

    public List<Reference> references() {
        return references;
    }

    public int lineCount() {
        return lineCount;
    }

    public static SourceUnit read(Path file, String relativePath, Set<String> referenceRoots) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Stripped stripped = strip(text);
        String[] codeLines = stripped.code.split("\n", -1);

        String declaredPackage = "";
        int declaredPackageLine = 1;
        List<Reference> references = new ArrayList<>();
        java.util.Map<String, String> importedTypes = new java.util.LinkedHashMap<>();
        List<Integer> declarationLines = new ArrayList<>();

        for (int index = 0; index < codeLines.length; index++) {
            String line = codeLines[index];
            int lineNumber = index + 1;

            if (declaredPackage.isEmpty()) {
                Matcher packageMatcher = JAVA_PACKAGE.matcher(line);
                if (packageMatcher.matches()) {
                    declaredPackage = packageMatcher.group(1);
                    declaredPackageLine = lineNumber;
                    continue;
                }
            }

            Matcher importMatcher = IMPORT.matcher(line);
            if (importMatcher.matches()) {
                String imported = importMatcher.group(1);
                boolean wildcard = imported.endsWith(".*");
                if (wildcard) {
                    imported = imported.substring(0, imported.length() - 2);
                } else if (line.contains("import static ")) {
                    int lastDot = imported.lastIndexOf('.');
                    if (lastDot > 0) {
                        imported = imported.substring(0, lastDot);
                    }
                }
                references.add(new Reference(lineNumber, imported, Origin.IMPORT));
                if (!wildcard) {
                    int lastDot = imported.lastIndexOf('.');
                    if (lastDot > 0) {
                        importedTypes.put(imported.substring(lastDot + 1), imported);
                    }
                }
                continue;
            }

            Matcher qualified = QUALIFIED.matcher(line);
            while (qualified.find()) {
                String symbol = qualified.group(1);
                if (referenceRoots.contains(rootOf(symbol))) {
                    references.add(new Reference(lineNumber, symbol, Origin.QUALIFIED_NAME));
                }
            }

            Matcher qualifiedCall = QUALIFIED_CALL.matcher(line);
            while (qualifiedCall.find()) {
                String symbol = qualifiedCall.group(1);
                if (referenceRoots.contains(rootOf(symbol))) {
                    references.add(new Reference(lineNumber, symbol, Origin.QUALIFIED_CALL));
                }
            }

            if (DECLARATION.matcher(line).matches()) {
                declarationLines.add(lineNumber);
            }
        }

        // A type named in a public or protected declaration is resolved through
        // the file's own imports, so a leaked adapter return type is visible even
        // though the line itself contains only a simple name.
        for (int lineNumber : declarationLines) {
            String line = codeLines[lineNumber - 1];
            Matcher identifier = IDENTIFIER.matcher(line);
            while (identifier.find()) {
                String qualifiedName = importedTypes.get(identifier.group(1));
                if (qualifiedName != null) {
                    references.add(new Reference(lineNumber, qualifiedName, Origin.PUBLIC_SIGNATURE));
                }
            }
        }

        for (Literal literal : stripped.literals) {
            String value = literal.value.trim();
            if (LITERAL_LOOKS_QUALIFIED.matcher(value).matches() && referenceRoots.contains(rootOf(value))) {
                references.add(new Reference(literal.line, value, Origin.STRING_LITERAL));
            }
        }

        references.sort((left, right) -> {
            int byLine = Integer.compare(left.line(), right.line());
            if (byLine != 0) {
                return byLine;
            }
            int bySymbol = left.symbol().compareTo(right.symbol());
            return bySymbol != 0 ? bySymbol : left.origin().compareTo(right.origin());
        });

        return new SourceUnit(file, relativePath, declaredPackage, declaredPackageLine,
                List.copyOf(references), codeLines.length);
    }

    private static String rootOf(String qualified) {
        int dot = qualified.indexOf('.');
        return dot < 0 ? qualified : qualified.substring(0, dot);
    }

    private record Literal(int line, String value) {
    }

    private record Stripped(String code, List<Literal> literals) {
    }

    private static Stripped strip(String text) {
        StringBuilder code = new StringBuilder(text.length());
        List<Literal> literals = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int literalStartLine = 1;
        int line = 1;
        int index = 0;
        int length = text.length();

        final int CODE = 0;
        final int LINE_COMMENT = 1;
        final int BLOCK_COMMENT = 2;
        final int STRING = 3;
        final int CHAR = 4;
        final int TEXT_BLOCK = 5;
        int state = CODE;

        while (index < length) {
            char current = text.charAt(index);
            char next = index + 1 < length ? text.charAt(index + 1) : '\0';
            char afterNext = index + 2 < length ? text.charAt(index + 2) : '\0';

            switch (state) {
                case CODE -> {
                    if (current == '/' && next == '/') {
                        state = LINE_COMMENT;
                        code.append("  ");
                        index += 2;
                        continue;
                    }
                    if (current == '/' && next == '*') {
                        state = BLOCK_COMMENT;
                        code.append("  ");
                        index += 2;
                        continue;
                    }
                    if (current == '"' && next == '"' && afterNext == '"') {
                        state = TEXT_BLOCK;
                        literal.setLength(0);
                        literalStartLine = line;
                        code.append("   ");
                        index += 3;
                        continue;
                    }
                    if (current == '"') {
                        state = STRING;
                        literal.setLength(0);
                        literalStartLine = line;
                        code.append(' ');
                        index++;
                        continue;
                    }
                    if (current == '\'') {
                        state = CHAR;
                        code.append(' ');
                        index++;
                        continue;
                    }
                    code.append(current);
                    if (current == '\n') {
                        line++;
                    }
                    index++;
                }
                case LINE_COMMENT -> {
                    if (current == '\n') {
                        state = CODE;
                        code.append('\n');
                        line++;
                    } else {
                        code.append(' ');
                    }
                    index++;
                }
                case BLOCK_COMMENT -> {
                    if (current == '*' && next == '/') {
                        state = CODE;
                        code.append("  ");
                        index += 2;
                        continue;
                    }
                    code.append(current == '\n' ? '\n' : ' ');
                    if (current == '\n') {
                        line++;
                    }
                    index++;
                }
                case STRING -> {
                    if (current == '\\' && index + 1 < length) {
                        literal.append(next);
                        code.append("  ");
                        if (next == '\n') {
                            line++;
                        }
                        index += 2;
                        continue;
                    }
                    if (current == '"') {
                        state = CODE;
                        literals.add(new Literal(literalStartLine, literal.toString()));
                        code.append(' ');
                        index++;
                        continue;
                    }
                    literal.append(current);
                    code.append(current == '\n' ? '\n' : ' ');
                    if (current == '\n') {
                        line++;
                    }
                    index++;
                }
                case CHAR -> {
                    if (current == '\\' && index + 1 < length) {
                        code.append("  ");
                        index += 2;
                        continue;
                    }
                    if (current == '\'') {
                        state = CODE;
                    }
                    code.append(current == '\n' ? '\n' : ' ');
                    if (current == '\n') {
                        line++;
                    }
                    index++;
                }
                case TEXT_BLOCK -> {
                    if (current == '"' && next == '"' && afterNext == '"') {
                        state = CODE;
                        literals.add(new Literal(literalStartLine, literal.toString()));
                        code.append("   ");
                        index += 3;
                        continue;
                    }
                    literal.append(current);
                    code.append(current == '\n' ? '\n' : ' ');
                    if (current == '\n') {
                        line++;
                    }
                    index++;
                }
                default -> throw new IllegalStateException("unreachable strip state " + state);
            }
        }
        return new Stripped(code.toString(), literals);
    }
}
