package dev.voidcraft.engine.record;

import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.model.space.BlockCell;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Writes a record as words with a space between them, and reads it back. A record is its parts in order, so a new part
 * or a new kind of change needs no code here. A sealed type starts with the place of its kind in the list of kinds, so
 * new kinds go at the end of that list or need a new file version.
 */
final class RecordCodec {

    private RecordCodec() {
    }

    static String write(Object value, Type type) {
        StringBuilder out = new StringBuilder();
        write(out, value, type);
        return out.substring(1);
    }

    private static void write(StringBuilder out, Object value, Type type) {
        Class<?> raw = raw(type);
        if (raw == double.class || raw == Double.class) {
            word(out, Double.toHexString((Double) value));
        } else if (raw == String.class) {
            word(out, escape((String) value));
        } else if (raw.isPrimitive() || Number.class.isAssignableFrom(raw) || raw == Boolean.class) {
            word(out, value.toString());
        } else if (raw.isEnum()) {
            word(out, ((Enum<?>) value).name());
        } else if (raw == Optional.class) {
            Optional<?> optional = (Optional<?>) value;
            word(out, optional.isPresent() ? "1" : "0");
            optional.ifPresent(present -> write(out, present, part(type, 0)));
        } else if (raw == OptionalDouble.class) {
            OptionalDouble optional = (OptionalDouble) value;
            word(out, optional.isPresent() ? Double.toHexString(optional.getAsDouble()) : "-");
        } else if (raw == List.class) {
            List<?> list = (List<?>) value;
            word(out, Integer.toString(list.size()));
            list.forEach(each -> write(out, each, part(type, 0)));
        } else if (raw == SortedMap.class) {
            SortedMap<?, ?> map = (SortedMap<?, ?>) value;
            word(out, Integer.toString(map.size()));
            map.forEach((key, each) -> {
                write(out, key, part(type, 0));
                write(out, each, part(type, 1));
            });
        } else if (raw == BodyCells.class) {
            writeCells(out, (BodyCells) value);
        } else if (raw == CellMask.class) {
            List<BlockCell> cells = ((CellMask) value).cells();
            word(out, Integer.toString(cells.size()));
            cells.forEach(cell -> write(out, cell, BlockCell.class));
        } else if (raw.isSealed()) {
            Class<?>[] kinds = raw.getPermittedSubclasses();
            for (int kind = 0; kind < kinds.length; kind++) {
                if (kinds[kind].isInstance(value)) {
                    word(out, Integer.toString(kind));
                    write(out, value, kinds[kind]);
                    return;
                }
            }
            throw new IllegalStateException(value.getClass() + " is not a kind of " + raw);
        } else if (raw.isRecord()) {
            for (RecordComponent part : raw.getRecordComponents()) {
                write(out, get(part, value), part.getGenericType());
            }
        } else {
            throw new IllegalStateException("a recording cannot hold a " + raw);
        }
    }

    /** Cells as runs along x: x, y, z, how many, and their material number. */
    private static void writeCells(StringBuilder out, BodyCells cells) {
        List<int[]> runs = new ArrayList<>();
        cells.forEach((x, y, z, material) -> {
            int[] last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
            if (last != null && last[1] == y && last[2] == z && last[0] + last[3] == x && last[4] == material) {
                last[3]++;
            } else {
                runs.add(new int[] {x, y, z, 1, material});
            }
        });
        word(out, Integer.toString(runs.size()));
        for (int[] run : runs) {
            for (int number : run) {
                word(out, Integer.toString(number));
            }
        }
    }

    private static void word(StringBuilder out, String word) {
        out.append(' ').append(word);
    }

    private static String escape(String text) {
        return "'" + text.replace("%", "%25").replace(" ", "%20").replace("\n", "%0A").replace("\r", "%0D");
    }

    private static String unescape(String word) {
        return word.substring(1).replace("%0D", "\r").replace("%0A", "\n").replace("%20", " ").replace("%25", "%");
    }

    private static Class<?> raw(Type type) {
        return type instanceof ParameterizedType generic ? (Class<?>) generic.getRawType() : (Class<?>) type;
    }

    private static Type part(Type type, int index) {
        return ((ParameterizedType) type).getActualTypeArguments()[index];
    }

    private static Object get(RecordComponent part, Object from) {
        try {
            return part.getAccessor().invoke(from);
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException(failed);
        }
    }

    /** Reads the words of one line. */
    static final class Reader {

        private final String[] words;
        private final int version;
        private int next;

        Reader(String line) {
            this(line, RecordingFile.VERSION);
        }

        Reader(String line, int version) {
            this.version = version;
            this.words = line.split(" ");
        }

        <T> T read(Class<T> type) {
            return type.cast(read((Type) type));
        }

        void finish() {
            if (next != words.length) {
                throw new IllegalArgumentException("unexpected data at end of recording line");
            }
        }

        private Object read(Type type) {
            Class<?> raw = raw(type);
            if (raw == double.class || raw == Double.class) {
                return Double.valueOf(word());
            } else if (raw == long.class || raw == Long.class) {
                return Long.valueOf(word());
            } else if (raw == int.class || raw == Integer.class) {
                return Integer.valueOf(word());
            } else if (raw == boolean.class || raw == Boolean.class) {
                return Boolean.valueOf(word());
            } else if (raw == String.class) {
                return unescape(word());
            } else if (raw.isEnum()) {
                String name = word();
                for (Object constant : raw.getEnumConstants()) {
                    if (((Enum<?>) constant).name().equals(name)) {
                        return constant;
                    }
                }
                throw new IllegalStateException(raw.getSimpleName() + " has no " + name);
            } else if (raw == Optional.class) {
                return switch (word()) {
                    case "0" -> Optional.empty();
                    case "1" -> Optional.of(read(part(type, 0)));
                    default -> throw new IllegalArgumentException("invalid presence flag in recording");
                };
            } else if (raw == OptionalDouble.class) {
                String word = word();
                return word.equals("-") ? OptionalDouble.empty() : OptionalDouble.of(Double.parseDouble(word));
            } else if (raw == List.class) {
                int size = Integer.parseInt(word());
                List<Object> list = new ArrayList<>();
                for (int index = 0; index < size; index++) {
                    list.add(read(part(type, 0)));
                }
                return list;
            } else if (raw == SortedMap.class) {
                int size = Integer.parseInt(word());
                Map<Object, Object> map = new TreeMap<>();
                for (int index = 0; index < size; index++) {
                    Object key = read(part(type, 0));
                    map.put(key, read(part(type, 1)));
                }
                return map;
            } else if (raw == BodyCells.class) {
                return readCells();
            } else if (raw == CellMask.class) {
                int size = Integer.parseInt(word());
                List<BlockCell> cells = new ArrayList<>();
                for (int index = 0; index < size; index++) {
                    cells.add(read(BlockCell.class));
                }
                return CellMask.of(cells);
            } else if (raw.isSealed()) {
                return read((Type) raw.getPermittedSubclasses()[Integer.parseInt(word())]);
            } else if (raw.isRecord()) {
                return readRecord(raw);
            }
            throw new IllegalStateException("a recording cannot hold a " + raw);
        }

        private BodyCells readCells() {
            BodyCells.Builder cells = BodyCells.builder();
            int runs = Integer.parseInt(word());
            for (int run = 0; run < runs; run++) {
                int x = Integer.parseInt(word());
                int y = Integer.parseInt(word());
                int z = Integer.parseInt(word());
                int length = Integer.parseInt(word());
                cells.box(x, y, z, x + length - 1, y, z, Integer.parseInt(word()));
            }
            return cells.build();
        }

        private Object readRecord(Class<?> raw) {
            RecordComponent[] parts = raw.getRecordComponents();
            Class<?>[] types = new Class<?>[parts.length];
            Object[] values = new Object[parts.length];
            for (int index = 0; index < parts.length; index++) {
                types[index] = parts[index].getType();
                if (version == 1 && raw == ContactPatch.class && parts[index].getName().equals("impact")) {
                    values[index] = Optional.empty();
                } else if (version == 1 && raw == RecordedStep.class && parts[index].getName().equals("groups")) {
                    values[index] = List.of();
                } else if (version == 2 && raw == RecordedStep.Group.class
                        && parts[index].getName().equals("members")) {
                    values[index] = List.of();
                } else if (version < 4 && raw == RecordedStep.Group.class && parts[index].getName().equals("ledger")) {
                    values[index] = Optional.empty();
                } else {
                    values[index] = read(parts[index].getGenericType());
                }
            }
            try {
                return raw.getDeclaredConstructor(types).newInstance(values);
            } catch (ReflectiveOperationException failed) {
                throw new IllegalStateException("cannot read a " + raw.getSimpleName(), failed);
            }
        }

        private String word() {
            return words[next++];
        }
    }
}
