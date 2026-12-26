package dev.voidcraft.buildtools.boundary;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A minimal JVM class-file reader.
 *
 * <p>It extracts exactly what the ADR-0002 boundary rule needs — every type this
 * class references, and the subset of those that appear in a public or protected
 * declaration — and nothing else. It exists rather than a bytecode library
 * because ADR-0001 pins and checksums the dependency graph: an architecture gate
 * that forced a new third-party artifact into that graph would be a poor trade
 * for a few hundred lines of well-specified parsing.</p>
 *
 * <p>Reference: JVMS §4 (The {@code class} File Format).</p>
 */
final class ClassFile {

    private static final int CONSTANT_UTF8 = 1;
    private static final int CONSTANT_INTEGER = 3;
    private static final int CONSTANT_FLOAT = 4;
    private static final int CONSTANT_LONG = 5;
    private static final int CONSTANT_DOUBLE = 6;
    private static final int CONSTANT_CLASS = 7;
    private static final int CONSTANT_STRING = 8;
    private static final int CONSTANT_FIELDREF = 9;
    private static final int CONSTANT_METHODREF = 10;
    private static final int CONSTANT_INTERFACE_METHODREF = 11;
    private static final int CONSTANT_NAME_AND_TYPE = 12;
    private static final int CONSTANT_METHOD_HANDLE = 15;
    private static final int CONSTANT_METHOD_TYPE = 16;
    private static final int CONSTANT_DYNAMIC = 17;
    private static final int CONSTANT_INVOKE_DYNAMIC = 18;
    private static final int CONSTANT_MODULE = 19;
    private static final int CONSTANT_PACKAGE = 20;

    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_PROTECTED = 0x0004;

    private final String binaryName;
    private final Set<String> referencedTypes;
    private final Set<String> exposedTypes;
    private final Set<String> constants;

    private ClassFile(String binaryName, Set<String> referencedTypes, Set<String> exposedTypes,
                      Set<String> constants) {
        this.binaryName = binaryName;
        this.referencedTypes = referencedTypes;
        this.exposedTypes = exposedTypes;
        this.constants = constants;
    }

    /** Fully qualified binary name of the class, for example {@code a.b.C$D}. */
    String binaryName() {
        return binaryName;
    }

    /** Every type this class references, however the reference was written. */
    Set<String> referencedTypes() {
        return referencedTypes;
    }

    /**
     * Types reachable from a caller: the supertypes of a public or protected
     * class, and the parameter, return, and field types of its public or
     * protected members, including generic type arguments.
     */
    Set<String> exposedTypes() {
        return exposedTypes;
    }

    /**
     * Every text the class file holds, strings among them. This is wider than the string constants on purpose: an
     * annotation's values, and so a mixin's targets, are stored as bare text that no string constant points at. The
     * compiler has already joined constant pieces and laid out text blocks, so a name is in one piece here.
     */
    Set<String> constants() {
        return constants;
    }

    static ClassFile read(InputStream rawInput) throws IOException {
        try (DataInputStream input = new DataInputStream(rawInput)) {
            int magic = input.readInt();
            if (magic != 0xCAFEBABE) {
                throw new IOException("not a class file: bad magic 0x" + Integer.toHexString(magic));
            }
            input.readUnsignedShort(); // minor version
            input.readUnsignedShort(); // major version

            int poolCount = input.readUnsignedShort();
            String[] utf8 = new String[poolCount];
            int[] tags = new int[poolCount];
            int[] firstRef = new int[poolCount];
            int[] secondRef = new int[poolCount];

            for (int index = 1; index < poolCount; index++) {
                int tag = input.readUnsignedByte();
                tags[index] = tag;
                switch (tag) {
                    case CONSTANT_UTF8 -> utf8[index] = input.readUTF();
                    case CONSTANT_CLASS, CONSTANT_STRING, CONSTANT_METHOD_TYPE,
                         CONSTANT_MODULE, CONSTANT_PACKAGE ->
                            firstRef[index] = input.readUnsignedShort();
                    case CONSTANT_FIELDREF, CONSTANT_METHODREF, CONSTANT_INTERFACE_METHODREF,
                         CONSTANT_NAME_AND_TYPE, CONSTANT_DYNAMIC, CONSTANT_INVOKE_DYNAMIC -> {
                        firstRef[index] = input.readUnsignedShort();
                        secondRef[index] = input.readUnsignedShort();
                    }
                    case CONSTANT_INTEGER, CONSTANT_FLOAT -> input.readInt();
                    case CONSTANT_LONG, CONSTANT_DOUBLE -> {
                        input.readLong();
                        // Long and double occupy two constant pool slots (JVMS 4.4.5).
                        index++;
                    }
                    case CONSTANT_METHOD_HANDLE -> {
                        input.readUnsignedByte();
                        firstRef[index] = input.readUnsignedShort();
                    }
                    default -> throw new IOException("unsupported constant pool tag " + tag
                            + " at index " + index);
                }
            }

            Set<String> referenced = new LinkedHashSet<>();
            Set<String> exposed = new LinkedHashSet<>();
            Set<String> constants = new LinkedHashSet<>();

            for (int index = 1; index < poolCount; index++) {
                switch (tags[index]) {
                    case CONSTANT_CLASS -> addInternalName(referenced, utf8[firstRef[index]]);
                    case CONSTANT_METHOD_TYPE -> addDescriptorTypes(referenced, utf8[firstRef[index]]);
                    case CONSTANT_NAME_AND_TYPE -> addDescriptorTypes(referenced, utf8[secondRef[index]]);
                    case CONSTANT_UTF8 -> {
                        // Annotation element values are the one place a type name
                        // can exist with no backing CONSTANT_Class, because this
                        // reader skips annotation attribute bodies. Their
                        // descriptors are still interned here.
                        //
                        // The shape test is deliberately narrow: a field
                        // descriptor, optionally arrayed. It is NOT extended to
                        // method descriptors — a `(`-and-`;` test matches ordinary
                        // prose such as "(x, y) coordinates: Lat/Long; degrees",
                        // which would fail the build on a string literal with no
                        // suppression available. Declared members' descriptors are
                        // recorded directly below, so nothing is lost.
                        String value = utf8[index];
                        constants.add(value);
                        int arrayDepth = 0;
                        while (arrayDepth < value.length() && value.charAt(arrayDepth) == '[') {
                            arrayDepth++;
                        }
                        String element = value.substring(arrayDepth);
                        if (element.length() > 2
                                && element.charAt(0) == 'L'
                                && element.charAt(element.length() - 1) == ';'
                                && element.indexOf('/') > 0) {
                            addDescriptorTypes(referenced, element);
                        }
                    }
                    default -> {
                        // Other constants carry no type reference of their own.
                    }
                }
            }

            int classAccess = input.readUnsignedShort();
            String thisName = internalToBinary(utf8[firstRef[input.readUnsignedShort()]]);

            int superIndex = input.readUnsignedShort();
            List<String> supertypes = new ArrayList<>();
            if (superIndex != 0) {
                supertypes.add(internalToBinary(utf8[firstRef[superIndex]]));
            }
            int interfaceCount = input.readUnsignedShort();
            for (int index = 0; index < interfaceCount; index++) {
                supertypes.add(internalToBinary(utf8[firstRef[input.readUnsignedShort()]]));
            }
            if (isExposed(classAccess)) {
                exposed.addAll(supertypes);
            }

            // Fields, then methods: identical shape (JVMS 4.5, 4.6).
            for (int pass = 0; pass < 2; pass++) {
                int count = input.readUnsignedShort();
                for (int member = 0; member < count; member++) {
                    int access = input.readUnsignedShort();
                    input.readUnsignedShort(); // name index
                    String descriptor = utf8[input.readUnsignedShort()];
                    // Always a reference, whatever the member's visibility. A
                    // non-public method whose parameter type is never touched in
                    // the body leaves that type in exactly one place — this
                    // descriptor — with no CONSTANT_Class entry to find it by.
                    addDescriptorTypes(referenced, descriptor);
                    boolean exposedMember = isExposed(classAccess) && isExposed(access);
                    if (exposedMember) {
                        addDescriptorTypes(exposed, descriptor);
                    }
                    readAttributes(input, utf8, tags, firstRef,
                            exposedMember ? exposed : null, referenced);
                }
            }
            // The class's own Signature carries a generic supertype such as
            // `implements Supplier<ServerShip>`, and an interface-first type bound
            // such as `<T extends Serializable & ServerShip>` that erasure hides
            // from every descriptor. Both are part of the public surface of an
            // exposed class, so the sink has to be `exposed`, not null.
            readAttributes(input, utf8, tags, firstRef,
                    isExposed(classAccess) ? exposed : null, referenced);

            referenced.remove(thisName);
            exposed.remove(thisName);
            return new ClassFile(thisName, referenced, exposed, constants);
        }
    }

    private static void readAttributes(DataInputStream input,
                                       String[] utf8,
                                       int[] tags,
                                       int[] firstRef,
                                       Set<String> exposedSink,
                                       Set<String> referencedSink) throws IOException {
        int count = input.readUnsignedShort();
        for (int index = 0; index < count; index++) {
            String name = utf8[input.readUnsignedShort()];
            long length = Integer.toUnsignedLong(input.readInt());
            if ("Exceptions".equals(name) && length >= 2) {
                // A thrown type is part of the public surface: a caller has to
                // name it to catch it. The constant pool keeps `referenced`
                // honest on its own, so this exists for the signature rule.
                int exceptionCount = input.readUnsignedShort();
                long consumed = 2;
                for (int exception = 0; exception < exceptionCount && consumed + 2 <= length; exception++) {
                    int poolIndex = input.readUnsignedShort();
                    consumed += 2;
                    if (poolIndex > 0 && poolIndex < tags.length && tags[poolIndex] == CONSTANT_CLASS) {
                        String thrown = internalToBinary(utf8[firstRef[poolIndex]]);
                        if (referencedSink != null) {
                            referencedSink.add(thrown);
                        }
                        if (exposedSink != null) {
                            exposedSink.add(thrown);
                        }
                    }
                }
                input.skipNBytes(length - consumed);
            } else if ("Signature".equals(name) && length == 2) {
                // The generic signature carries type arguments that the erased
                // descriptor has already thrown away, which is where a leak such
                // as List<ServerShip> would otherwise hide.
                String signature = utf8[input.readUnsignedShort()];
                addDescriptorTypes(referencedSink, signature);
                if (exposedSink != null) {
                    addDescriptorTypes(exposedSink, signature);
                }
            } else {
                input.skipNBytes(length);
            }
        }
    }

    private static boolean isExposed(int accessFlags) {
        return (accessFlags & (ACC_PUBLIC | ACC_PROTECTED)) != 0;
    }

    private static void addInternalName(Set<String> sink, String internalName) {
        if (internalName == null || internalName.isEmpty()) {
            return;
        }
        if (internalName.charAt(0) == '[') {
            // An array constant stores a descriptor rather than an internal name.
            addDescriptorTypes(sink, internalName);
            return;
        }
        sink.add(internalToBinary(internalName));
    }

    /**
     * Extracts every object type named by a field descriptor, method descriptor,
     * or generic signature. Type variables ({@code T...;}) are deliberately not
     * type names and are skipped.
     */
    private static void addDescriptorTypes(Set<String> sink, String descriptor) {
        if (sink == null || descriptor == null) {
            return;
        }
        int index = 0;
        while (index < descriptor.length()) {
            char current = descriptor.charAt(index);
            if (current != 'L') {
                index++;
                continue;
            }
            int end = index + 1;
            while (end < descriptor.length()
                    && descriptor.charAt(end) != ';'
                    && descriptor.charAt(end) != '<') {
                end++;
            }
            if (end >= descriptor.length()) {
                return;
            }
            String internalName = descriptor.substring(index + 1, end);
            if (!internalName.isEmpty()) {
                sink.add(internalToBinary(internalName));
            }
            index = end + 1;
        }
    }

    private static String internalToBinary(String internalName) {
        return internalName.replace('/', '.');
    }
}
