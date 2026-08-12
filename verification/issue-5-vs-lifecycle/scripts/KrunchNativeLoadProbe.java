/**
 * Loads a Krunch JNI shared library by absolute path and reports exactly what
 * the JVM said.
 *
 * <p>Used by the negative native experiments. A corrupted or truncated native
 * payload has to fail somewhere; this pins down where, and with which message,
 * so the failure signature in ADR-0005 is quoted rather than paraphrased. It is
 * run twice — once against the untouched library extracted from the pinned
 * Valkyrien Skies jar, and once against a corrupted copy — because a negative
 * result only means something next to a positive control.</p>
 *
 * <p>Deliberately standalone: corrupting the shared Loom mod cache to stage this
 * inside a real server run would poison every other cell on the machine.</p>
 *
 * <p>Usage: {@code java KrunchNativeLoadProbe.java <absolute-path-to-library>}
 * Exit 0 when the library loaded, 1 when it did not, 2 on bad usage.</p>
 */
public final class KrunchNativeLoadProbe {

    private KrunchNativeLoadProbe() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("usage: KrunchNativeLoadProbe <absolute-path-to-library>");
            System.exit(2);
        }
        System.out.println("library=" + args[0]);
        System.out.println("osName=" + System.getProperty("os.name"));
        System.out.println("osArch=" + System.getProperty("os.arch"));
        System.out.println("javaVersion=" + System.getProperty("java.version"));
        try {
            System.load(args[0]);
            System.out.println("result=LOADED");
            System.exit(0);
        } catch (UnsatisfiedLinkError | SecurityException failure) {
            System.out.println("result=FAILED");
            System.out.println("errorClass=" + failure.getClass().getName());
            System.out.println("errorMessage=" + failure.getMessage());
            System.exit(1);
        }
    }
}
