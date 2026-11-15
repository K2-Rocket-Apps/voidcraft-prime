import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Issue #702 stage 3: crew files written by unprotected builds are read the same by the protected jar.
 *
 * <p>Run with the Java source launcher (no build step, no classpath):
 * <pre>
 * java verification/protected-jar/CrewFixtureCheck.java check \
 *     &lt;plain.jar&gt; &lt;protected.jar&gt; &lt;mapping.txt&gt; &lt;out-dir&gt; &lt;fixture.hex&gt;...
 * java verification/protected-jar/CrewFixtureCheck.java write-v3 \
 *     &lt;plain.jar&gt; &lt;v2-fixture.hex&gt; &lt;out.hex&gt;
 * </pre>
 *
 * <p>Each jar is loaded in a class loader of its own, so the protected classes are exactly the protected jar's. The
 * protected jar's {@code CrewCodec} and its {@code encode}/{@code decode} are found by their renamed names through
 * the mapping. Each fixture is decoded by both, and both results are rendered by one reflective walk that names
 * records, components, sealed variants and enum constants. The protected jar keeps every one of those names
 * (inventory section 4), so equal renderings mean equal values. Then each build's encoding of the other's value is
 * compared byte for byte. Finally the protected decoder is handed a truncated file, and its stack trace and the
 * plain jar's are written for ReTrace to compare.
 *
 * <p>Prints PASS/FAIL per assertion; exits 1 on any FAIL.
 */
public final class CrewFixtureCheck {

    private static final String CODEC = "dev.voidcraft.persistence.crew.CrewCodec";
    private static final String SNAPSHOT = "dev.voidcraft.model.crew.CrewShipSnapshot";
    private static int failures;

    public static void main(String[] args) throws Exception {
        if (args.length >= 4 && args[0].equals("write-v3")) {
            Codec plain = Codec.plain(Path.of(args[1]));
            Object snapshot = plain.decode(fixture(Path.of(args[2])));
            byte[] v3 = plain.encode(snapshot);
            String hex = HexFormat.of().formatHex(v3);
            StringBuilder lines = new StringBuilder();
            for (int i = 0; i < hex.length(); i += 100) {
                lines.append(hex, i, Math.min(hex.length(), i + 100)).append('\n');
            }
            Files.writeString(Path.of(args[3]), lines.toString(), StandardCharsets.US_ASCII);
            System.out.println("wrote " + args[3] + ": schema " + schema(v3) + ", " + v3.length + " bytes");
            return;
        }
        if (args.length < 6 || !args[0].equals("check")) {
            System.err.println("usage: check <plain.jar> <protected.jar> <mapping.txt> <out-dir> <fixture.hex>...");
            System.exit(2);
        }
        Codec plain = Codec.plain(Path.of(args[1]));
        Codec protectedCodec = Codec.mapped(Path.of(args[2]), Path.of(args[3]));
        Path out = Path.of(args[4]);
        Files.createDirectories(out);
        check(!protectedCodec.className.equals(CODEC), "the protected CrewCodec is renamed ("
                + protectedCodec.className + "), so this run reaches it only through the mapping");
        for (String name : Arrays.asList(args).subList(5, args.length)) {
            Path path = Path.of(name);
            byte[] bytes = fixture(path);
            int schema = schema(bytes);
            String label = path.getFileName() + " (schema " + schema + ", " + bytes.length + " bytes)";
            Object fromPlain = plain.decode(bytes);
            Object fromProtected = protectedCodec.decode(bytes);
            String plainText = render(fromPlain);
            String protectedText = render(fromProtected);
            Files.writeString(out.resolve(path.getFileName() + ".plain.txt"), plainText);
            Files.writeString(out.resolve(path.getFileName() + ".protected.txt"), protectedText);
            check(plainText.equals(protectedText), label + ": the protected jar decodes the same value ("
                    + plainText.length() + " characters rendered)");
            check(fromProtected.getClass().getName().equals(SNAPSHOT),
                    label + ": the protected value is a " + SNAPSHOT + " by its kept name");
            int intents = count(protectedText, "HelmIntent(");
            int legacy = count(protectedText, "handling=Handling.LEGACY");
            if (schema < 3) {
                check(intents > 0 && intents == legacy, label + ": every HelmIntent took the legacy handling ("
                        + legacy + " of " + intents + ")");
            } else {
                check(intents > 0, label + ": " + intents + " HelmIntents read with their stored handling");
            }
            byte[] plainBytes = plain.encode(fromPlain);
            byte[] protectedBytes = protectedCodec.encode(fromProtected);
            check(Arrays.equals(plainBytes, protectedBytes), label + ": both builds write the same "
                    + plainBytes.length + " bytes (schema " + schema(protectedBytes) + ")");
            check(render(plain.decode(protectedBytes)).equals(plainText),
                    label + ": the unprotected jar reads what the protected one wrote");
            check(render(protectedCodec.decode(plainBytes)).equals(plainText),
                    label + ": the protected jar reads what the unprotected one wrote");
        }
        byte[] first = fixture(Path.of(args[5]));
        byte[] truncated = Arrays.copyOf(first, first.length - 1);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(truncated, Long.BYTES, truncated.length - Long.BYTES);
        java.nio.ByteBuffer.wrap(truncated).putLong(crc.getValue());
        String plainTrace = trace(plain, truncated);
        String protectedTrace = trace(protectedCodec, truncated);
        Files.writeString(out.resolve("trace.plain.txt"), plainTrace);
        Files.writeString(out.resolve("trace.protected.txt"), protectedTrace);
        check(plainTrace.contains("CorruptCrewDataException") && protectedTrace.contains("Exception"),
                "a truncated file is refused by both, and both stack traces were written for ReTrace");
        check(!protectedTrace.contains("RecordCodec") && !protectedTrace.contains("CrewCodec.java"),
                "the protected stack trace names no original class or source file");
        System.out.println(failures == 0 ? "PASS: 0 failed" : "FAIL: " + failures + " failed");
        System.exit(failures == 0 ? 0 : 1);
    }

    /** One jar's CrewCodec, reached by its name in that jar. */
    private record Codec(String className, Object instance, Method encode, Method decode) {

        static Codec plain(Path jar) throws Exception {
            return open(jar, CODEC, "encode", "decode");
        }

        static Codec mapped(Path jar, Path mapping) throws Exception {
            String className = null;
            String encode = null;
            String decode = null;
            boolean inCodec = false;
            for (String line : Files.readAllLines(mapping)) {
                if (!line.startsWith(" ") && !line.startsWith("#")) {
                    inCodec = line.startsWith(CODEC + " -> ");
                    if (inCodec) {
                        className = line.substring(line.indexOf(" -> ") + 4, line.length() - 1);
                    }
                } else if (inCodec && line.contains(" encode(" + SNAPSHOT + ") -> ")) {
                    encode = line.substring(line.lastIndexOf(" -> ") + 4);
                } else if (inCodec && line.contains(" decode(byte[]) -> ")) {
                    decode = line.substring(line.lastIndexOf(" -> ") + 4);
                }
            }
            if (className == null || encode == null || decode == null) {
                throw new IllegalStateException("the mapping does not name CrewCodec, encode and decode");
            }
            return open(jar, className, encode, decode);
        }

        private static Codec open(Path jar, String className, String encode, String decode) throws Exception {
            URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()},
                    ClassLoader.getPlatformClassLoader());
            Class<?> type = Class.forName(className, true, loader);
            Class<?> snapshot = Class.forName(SNAPSHOT, false, loader);
            return new Codec(className, type.getConstructor().newInstance(), type.getMethod(encode, snapshot),
                    type.getMethod(decode, byte[].class));
        }

        Object decode(byte[] bytes) throws Exception {
            return unwrap(() -> decode.invoke(instance, (Object) bytes));
        }

        byte[] encode(Object snapshot) throws Exception {
            return (byte[]) unwrap(() -> encode.invoke(instance, snapshot));
        }
    }

    private interface Call {
        Object call() throws Exception;
    }

    private static Object unwrap(Call call) throws Exception {
        try {
            return call.call();
        } catch (InvocationTargetException thrown) {
            if (thrown.getCause() instanceof Exception exception) {
                throw exception;
            }
            throw thrown;
        }
    }

    private static String trace(Codec codec, byte[] bytes) {
        try {
            codec.decode(bytes);
            return "no exception";
        } catch (Exception refused) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            refused.printStackTrace(new PrintStream(out, true, StandardCharsets.UTF_8));
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    /** A rendering that names every record, component, variant and constant, and nothing a build chooses. */
    static String render(Object value) throws Exception {
        if (value == null) {
            return "null";
        }
        if (value instanceof String text) {
            return '"' + text + '"';
        }
        if (value instanceof Number || value instanceof Boolean || value instanceof Character) {
            return value.getClass().getSimpleName() + ":" + value;
        }
        if (value instanceof Enum<?> constant) {
            return constant.getDeclaringClass().getSimpleName() + "." + constant.name();
        }
        if (value instanceof Optional<?> optional) {
            return optional.isPresent() ? "Optional[" + render(optional.get()) + "]" : "Optional.empty";
        }
        if (value instanceof OptionalInt || value instanceof OptionalLong || value instanceof OptionalDouble) {
            return value.toString();
        }
        if (value instanceof Collection<?> collection) {
            List<String> parts = new ArrayList<>();
            for (Object each : collection) {
                parts.add(render(each));
            }
            return (value instanceof List ? "[" : "{") + String.join(", ", parts) + (value instanceof List ? "]" : "}");
        }
        if (value instanceof Record) {
            List<String> parts = new ArrayList<>();
            for (RecordComponent component : value.getClass().getRecordComponents()) {
                Method accessor = component.getAccessor();
                accessor.setAccessible(true);
                parts.add(component.getName() + "=" + render(accessor.invoke(value)));
            }
            return value.getClass().getSimpleName() + "(" + String.join(", ", parts) + ")";
        }
        throw new IllegalStateException("not a crew shape: " + value.getClass().getName());
    }

    private static byte[] fixture(Path path) throws Exception {
        return HexFormat.of().parseHex(Files.readString(path, StandardCharsets.US_ASCII).replaceAll("\\s", ""));
    }

    private static int schema(byte[] bytes) {
        return java.nio.ByteBuffer.wrap(bytes).getInt(Long.BYTES);
    }

    private static int count(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) {
            found++;
        }
        return found;
    }

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }
}
