package dev.voidcraft.persistence.crew;

import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.station.CommandPayload;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Writes and reads a closed family of immutable model values by their declared shape (ADR-0112 D10).
 *
 * <p>Supported: primitives and their boxes, {@code String}, enums (by constant name), records (component by
 * component, rebuilt through the canonical constructor so every invariant the record checks is checked again),
 * sealed interfaces (by the simple name of the permitted record, resolved only among
 * {@link Class#getPermittedSubclasses}), {@code Optional}, {@code OptionalInt}, {@code OptionalLong},
 * {@code OptionalDouble}, {@code List} and {@code Set}. Anything else is refused on write, and a test walks every
 * type reachable from the crew snapshot to prove nothing else is reachable.
 *
 * <p><b>No class is ever named by the data.</b> Decoding starts from a declared type and descends only through
 * the declared types of record components and the permitted subclasses of sealed interfaces, so a corrupt or
 * hostile file can choose among the shapes the model already has and nothing else. Sizes and string lengths are
 * bounded so a corrupt length cannot allocate without limit.
 */
final class RecordCodec {

    static final int MAX_ELEMENTS = 4_096;
    static final int MAX_STRING_BYTES = 4_096;
    static final int MAX_DEPTH = 32;

    private RecordCodec() {
    }

    static void write(DataOutputStream out, Object value, Type type) throws IOException {
        write(out, value, type, 0);
    }

    static Object read(DataInputStream in, Type type) throws IOException {
        return read(in, type, 0, CrewCodec.VERSION);
    }

    /** Reads historical Helm and target shapes without consuming the following record fields. */
    static CrewShipSnapshot readLegacySnapshot(DataInputStream in, int schema) throws IOException {
        return (CrewShipSnapshot) read(in, CrewShipSnapshot.class, 0, schema);
    }

    /**
     * Whether a type, and everything reachable from it, is one this codec writes.
     *
     * @param type the root type
     * @param unsupported receives every type that is not
     */
    static void audit(Type type, List<String> unsupported) {
        audit(type, new LinkedHashSet<>(), unsupported);
    }

    private static void write(DataOutputStream out, Object value, Type type, int depth) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("value nests deeper than " + MAX_DEPTH);
        }
        if (value == null) {
            throw new IllegalArgumentException("null is not encodable as " + type.getTypeName());
        }
        Class<?> raw = rawOf(type);
        if (raw == long.class || raw == Long.class) {
            out.writeLong((Long) value);
        } else if (raw == int.class || raw == Integer.class) {
            out.writeInt((Integer) value);
        } else if (raw == boolean.class || raw == Boolean.class) {
            out.writeBoolean((Boolean) value);
        } else if (raw == double.class || raw == Double.class) {
            out.writeLong(Double.doubleToRawLongBits((Double) value));
        } else if (raw == float.class || raw == Float.class) {
            out.writeInt(Float.floatToRawIntBits((Float) value));
        } else if (raw == short.class || raw == Short.class) {
            out.writeShort((Short) value);
        } else if (raw == byte.class || raw == Byte.class) {
            out.writeByte((Byte) value);
        } else if (raw == char.class || raw == Character.class) {
            out.writeChar((Character) value);
        } else if (raw == String.class) {
            writeString(out, (String) value);
        } else if (raw.isEnum()) {
            writeString(out, ((Enum<?>) value).name());
        } else if (raw == Optional.class) {
            Optional<?> optional = (Optional<?>) value;
            out.writeBoolean(optional.isPresent());
            if (optional.isPresent()) {
                write(out, optional.orElseThrow(), argument(type), depth + 1);
            }
        } else if (raw == OptionalLong.class) {
            OptionalLong optional = (OptionalLong) value;
            out.writeBoolean(optional.isPresent());
            if (optional.isPresent()) {
                out.writeLong(optional.getAsLong());
            }
        } else if (raw == OptionalInt.class) {
            OptionalInt optional = (OptionalInt) value;
            out.writeBoolean(optional.isPresent());
            if (optional.isPresent()) {
                out.writeInt(optional.getAsInt());
            }
        } else if (raw == OptionalDouble.class) {
            OptionalDouble optional = (OptionalDouble) value;
            out.writeBoolean(optional.isPresent());
            if (optional.isPresent()) {
                out.writeLong(Double.doubleToRawLongBits(optional.getAsDouble()));
            }
        } else if (raw == List.class || raw == Set.class) {
            java.util.Collection<?> elements = (java.util.Collection<?>) value;
            if (elements.size() > MAX_ELEMENTS) {
                throw new IllegalArgumentException("collection exceeds " + MAX_ELEMENTS + " elements");
            }
            out.writeInt(elements.size());
            Type element = argument(type);
            for (Object each : elements) {
                write(out, each, element, depth + 1);
            }
        } else if (raw.isRecord()) {
            if (value.getClass() != raw) {
                throw new IllegalArgumentException(value.getClass() + " is not exactly " + raw);
            }
            for (RecordComponent component : raw.getRecordComponents()) {
                Object part;
                try {
                    part = component.getAccessor().invoke(value);
                } catch (IllegalAccessException | InvocationTargetException failure) {
                    throw new IllegalArgumentException("cannot read " + raw.getSimpleName() + "."
                            + component.getName(), failure);
                }
                write(out, part, component.getGenericType(), depth + 1);
            }
        } else if (raw.isSealed()) {
            Class<?> concrete = permitted(raw, value.getClass().getSimpleName());
            if (concrete != value.getClass()) {
                throw new IllegalArgumentException(value.getClass() + " is not a permitted " + raw.getSimpleName());
            }
            writeString(out, concrete.getSimpleName());
            write(out, value, concrete, depth + 1);
        } else {
            throw new IllegalArgumentException(type.getTypeName() + " is not an encodable shape");
        }
    }

    private static Object read(DataInputStream in, Type type, int depth, int schema) throws IOException {
        if (depth > MAX_DEPTH) {
            throw new CorruptCrewDataException("value nests deeper than " + MAX_DEPTH);
        }
        Class<?> raw = rawOf(type);
        if (raw == long.class || raw == Long.class) {
            return in.readLong();
        } else if (raw == int.class || raw == Integer.class) {
            return in.readInt();
        } else if (raw == boolean.class || raw == Boolean.class) {
            return in.readBoolean();
        } else if (raw == double.class || raw == Double.class) {
            return Double.longBitsToDouble(in.readLong());
        } else if (raw == float.class || raw == Float.class) {
            return Float.intBitsToFloat(in.readInt());
        } else if (raw == short.class || raw == Short.class) {
            return in.readShort();
        } else if (raw == byte.class || raw == Byte.class) {
            return in.readByte();
        } else if (raw == char.class || raw == Character.class) {
            return in.readChar();
        } else if (raw == String.class) {
            return readString(in);
        } else if (raw.isEnum()) {
            String name = readString(in);
            for (Object constant : raw.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(name)) {
                    return constant;
                }
            }
            throw new CorruptCrewDataException("no " + raw.getSimpleName() + " named " + name);
        } else if (raw == Optional.class) {
            return in.readBoolean() ? Optional.of(read(in, argument(type), depth + 1, schema))
                    : Optional.empty();
        } else if (raw == OptionalLong.class) {
            return in.readBoolean() ? OptionalLong.of(in.readLong()) : OptionalLong.empty();
        } else if (raw == OptionalInt.class) {
            return in.readBoolean() ? OptionalInt.of(in.readInt()) : OptionalInt.empty();
        } else if (raw == OptionalDouble.class) {
            return in.readBoolean() ? OptionalDouble.of(Double.longBitsToDouble(in.readLong()))
                    : OptionalDouble.empty();
        } else if (raw == List.class || raw == Set.class) {
            int size = in.readInt();
            if (size < 0 || size > MAX_ELEMENTS) {
                throw new CorruptCrewDataException("collection claims " + size + " elements");
            }
            Type element = argument(type);
            List<Object> elements = new ArrayList<>(size);
            for (int index = 0; index < size; index++) {
                elements.add(read(in, element, depth + 1, schema));
            }
            if (raw == List.class) {
                return List.copyOf(elements);
            }
            Set<Object> set = new LinkedHashSet<>(elements);
            if (set.size() != elements.size()) {
                throw new CorruptCrewDataException("set repeats an element");
            }
            return set;
        } else if (raw == CommandPayload.TargetSelectionPayload.class && schema < 4) {
            // V1–V3 have no aim variant name here. The optional index ends just before the task's priority.
            long token = in.readLong();
            OptionalInt index = (OptionalInt) read(in, OptionalInt.class, depth + 1, schema);
            try {
                return new CommandPayload.TargetSelectionPayload(token, index);
            } catch (IllegalArgumentException refused) {
                throw new CorruptCrewDataException("TargetSelectionPayload refused its stored fields: "
                        + refused.getMessage(), refused);
            }
        } else if (raw == AssistFlags.class && schema == 1) {
            // V1 stores exactly these four bits. The compatibility constructor defaults the new three to false;
            // reading the current record shape here would consume emergencyStop and the following task fields.
            return new AssistFlags(in.readBoolean(), in.readBoolean(), in.readBoolean(), in.readBoolean());
        } else if (raw.isRecord()) {
            RecordComponent[] components = raw.getRecordComponents();
            Class<?>[] types = new Class<?>[components.length];
            Object[] parts = new Object[components.length];
            for (int index = 0; index < components.length; index++) {
                types[index] = components[index].getType();
                parts[index] = raw == HelmIntent.class && schema < 3 && components[index].getName().equals("handling")
                        ? HelmIntent.Handling.LEGACY
                        : read(in, components[index].getGenericType(), depth + 1, schema);
            }
            try {
                Constructor<?> canonical = raw.getDeclaredConstructor(types);
                return canonical.newInstance(parts);
            } catch (InvocationTargetException refused) {
                throw new CorruptCrewDataException(raw.getSimpleName() + " refused its stored fields: "
                        + refused.getCause().getMessage(), refused.getCause());
            } catch (ReflectiveOperationException failure) {
                throw new CorruptCrewDataException("cannot rebuild " + raw.getSimpleName(), failure);
            }
        } else if (raw.isSealed()) {
            String name = readString(in);
            Class<?> concrete = permitted(raw, name);
            if (concrete == null) {
                throw new CorruptCrewDataException("no " + raw.getSimpleName() + " named " + name);
            }
            return read(in, concrete, depth + 1, schema);
        }
        throw new CorruptCrewDataException(type.getTypeName() + " is not a decodable shape");
    }

    private static void audit(Type type, Set<Type> seen, List<String> unsupported) {
        if (!seen.add(type)) {
            return;
        }
        Class<?> raw = rawOf(type);
        if (raw.isPrimitive() || raw == Long.class || raw == Integer.class || raw == Boolean.class
                || raw == Double.class || raw == Float.class || raw == Short.class || raw == Byte.class
                || raw == Character.class || raw == String.class || raw.isEnum() || raw == OptionalLong.class
                || raw == OptionalInt.class || raw == OptionalDouble.class) {
            return;
        }
        if (raw == Optional.class || raw == List.class || raw == Set.class) {
            if (!(type instanceof ParameterizedType)) {
                unsupported.add(type.getTypeName() + " (raw)");
                return;
            }
            audit(argument(type), seen, unsupported);
            return;
        }
        if (raw.isRecord()) {
            for (RecordComponent component : raw.getRecordComponents()) {
                audit(component.getGenericType(), seen, unsupported);
            }
            return;
        }
        if (raw.isSealed()) {
            Set<String> names = new LinkedHashSet<>();
            for (Class<?> permitted : raw.getPermittedSubclasses()) {
                if (!names.add(permitted.getSimpleName())) {
                    unsupported.add(raw.getName() + " permits two types named " + permitted.getSimpleName());
                }
                if (!permitted.isRecord()) {
                    unsupported.add(permitted.getName() + " (permitted by " + raw.getSimpleName()
                            + ", not a record)");
                    continue;
                }
                audit(permitted, seen, unsupported);
            }
            return;
        }
        unsupported.add(type.getTypeName());
    }

    private static Class<?> permitted(Class<?> sealed, String simpleName) {
        for (Class<?> permitted : sealed.getPermittedSubclasses()) {
            if (permitted.getSimpleName().equals(simpleName)) {
                return permitted;
            }
        }
        return null;
    }

    private static Class<?> rawOf(Type type) {
        if (type instanceof Class<?> raw) {
            return raw;
        }
        if (type instanceof ParameterizedType parameterized && parameterized.getRawType() instanceof Class<?> raw) {
            return raw;
        }
        throw new IllegalArgumentException(type.getTypeName() + " is not a concrete type");
    }

    private static Type argument(Type type) {
        if (type instanceof ParameterizedType parameterized && parameterized.getActualTypeArguments().length == 1) {
            return parameterized.getActualTypeArguments()[0];
        }
        throw new IllegalArgumentException(type.getTypeName() + " names no element type");
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING_BYTES) {
            throw new IllegalArgumentException("text exceeds " + MAX_STRING_BYTES + " bytes");
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING_BYTES) {
            throw new CorruptCrewDataException("text claims " + length + " bytes");
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
