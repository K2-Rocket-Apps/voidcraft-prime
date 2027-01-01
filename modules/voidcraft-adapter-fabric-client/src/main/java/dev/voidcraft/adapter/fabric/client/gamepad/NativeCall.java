package dev.voidcraft.adapter.fabric.client.gamepad;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Optional;

/** Late-link final java.lang.foreign on 22+ without introducing a class-file dependency in Java 17. */
interface NativeCall {
    long invoke(Object... args) throws Exception;

    static NativeCall link(Path library, String name, String signature) throws ReflectiveOperationException {
        String prefix = "java.lang.foreign.";
        Class<?> linker = Class.forName(prefix + "Linker");
        Class<?> lookup = Class.forName(prefix + "SymbolLookup");
        Class<?> arena = Class.forName(prefix + "Arena");
        Class<?> segment = Class.forName(prefix + "MemorySegment");
        Class<?> descriptor = Class.forName(prefix + "FunctionDescriptor");
        Class<?> layout = Class.forName(prefix + "MemoryLayout");
        Class<?> value = Class.forName(prefix + "ValueLayout");
        Object host = linker.getMethod("nativeLinker").invoke(null);
        Object symbols = library == null ? linker.getMethod("defaultLookup").invoke(host)
                : lookup.getMethod("libraryLookup", Path.class, arena)
                        .invoke(null, library, arena.getMethod("global").invoke(null));
        Object symbol = ((Optional<?>) lookup.getMethod("find", String.class).invoke(symbols, name)).orElseThrow();
        Object inputs = Array.newInstance(layout, signature.length() - 1);
        Object output = null;
        for (int i = 0; i < signature.length(); i++) {
            String field = switch (signature.charAt(i)) {
                case 'b' -> "JAVA_BYTE";
                case 'i' -> "JAVA_INT";
                case 'l' -> "JAVA_LONG";
                case 'p' -> "ADDRESS";
                default -> throw new IllegalArgumentException(signature);
            };
            Object type = value.getField(field).get(null);
            if (i == 0) {
                output = type;
            } else {
                Array.set(inputs, i - 1, type);
            }
        }
        Object abi = descriptor.getMethod("of", layout, inputs.getClass()).invoke(null, output, inputs);
        Object options = Array.newInstance(Class.forName(prefix + "Linker$Option"), 0);
        MethodHandle call = (MethodHandle) linker.getMethod("downcallHandle", segment, descriptor, options.getClass())
                .invoke(host, symbol, abi, options);
        Method buffer = segment.getMethod("ofBuffer", java.nio.Buffer.class);
        Method pointer = segment.getMethod("ofAddress", long.class);
        Method address = segment.getMethod("address");
        return args -> {
            for (int i = 0; i < args.length; ++i) {
                if (signature.charAt(i + 1) == 'p') {
                    args[i] = args[i] instanceof ByteBuffer bytes ? buffer.invoke(null, bytes)
                            : pointer.invoke(null, ((Number) args[i]).longValue());
                }
            }
            try {
                Object result = call.invokeWithArguments(args);
                return segment.isInstance(result) ? (long) address.invoke(result) : ((Number) result).longValue();
            } catch (Throwable error) {
                if (error instanceof Error fatal) {
                    throw fatal;
                }
                throw new java.io.IOException(name, error);
            }
        };
    }
}
