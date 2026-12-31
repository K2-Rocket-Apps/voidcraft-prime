package dev.voidcraft.bootstrap.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * One compiled mixin run without Mixin and without a game: its own handlers on an object of the class it is put into,
 * calling stand-ins in place of the classes it is there to call.
 *
 * <p>A mixin is a few lines between Minecraft and the class that does the work, and a test of that class passes with
 * those lines gone. The mixin's bytecode is made a subclass of its target here, so what it passes on, and what it does
 * with the answer, is what the game would see. Where Mixin would put a handler is read from its annotations and looked
 * up in the target's bytecode ({@link #placed}).
 */
final class MixinStage {

    private static final sun.misc.Unsafe UNSAFE = unsafe();

    private final ClassNode mixin;
    private final Class<?> staged;
    private final Object instance;

    /**
     * @param mixin the mixin's binary name
     * @param on the class to run it on: its target or a subclass
     * @param standIns by the class a handler calls, the class it calls here
     */
    MixinStage(String mixin, Class<?> on, Map<String, Class<?>> standIns) {
        this.mixin = read(mixin);
        Map<String, String> names = new HashMap<>();
        String name = this.mixin.name + "$Staged";
        names.put(this.mixin.name, name);
        standIns.forEach((from, to) -> names.put(from.replace('.', '/'), Type.getInternalName(to)));
        ClassNode subclass = new ClassNode();
        this.mixin.accept(new ClassRemapper(subclass, new SimpleRemapper(names)));
        subclass.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER;
        subclass.superName = Type.getInternalName(on);
        subclass.methods.removeIf(method -> method.name.equals("<init>")
                || (method.access & Opcodes.ACC_ABSTRACT) != 0);
        subclass.fields.removeIf(field -> annotation(field, Shadow.class) != null && inherited(on, field));
        subclass.innerClasses.clear();
        ClassWriter writer = new ClassWriter(0);
        subclass.accept(writer);
        staged = new Definer().define(name.replace('/', '.'), writer.toByteArray());
        instance = unmade(staged);
    }

    // Real mixins execute inside the target. Our subclass cannot read a private field, so keep a
    // staged copy for with() to populate, after checking the actual field name and descriptor.
    private static boolean inherited(Class<?> on, FieldNode shadow) {
        for (Class<?> type = on; type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getName().equals(shadow.name)) {
                    if (!Type.getDescriptor(field.getType()).equals(shadow.desc)) {
                        throw new AssertionError("Wrong descriptor for " + field);
                    }
                    return !java.lang.reflect.Modifier.isPrivate(field.getModifiers());
                }
            }
        }
        throw new AssertionError(on + " has no shadow target " + shadow.name);
    }

    /** The object the handlers run on. */
    Object self() {
        return instance;
    }

    /** Sets a field of the mixin or of the class it is put into. */
    MixinStage with(String field, Object value) {
        set(instance, field, value);
        return this;
    }

    /**
     * Runs a handler Mixin would call.
     *
     * @param handler its name
     * @param arguments what Mixin would pass
     * @return what it returns
     */
    Object run(String handler, Object... arguments) {
        for (Method method : staged.getDeclaredMethods()) {
            if (method.getName().equals(handler)) {
                method.setAccessible(true);
                try {
                    return method.invoke(instance, arguments);
                } catch (InvocationTargetException thrown) {
                    throw new AssertionError(handler + " threw", thrown.getCause());
                } catch (IllegalAccessException impossible) {
                    throw new AssertionError(impossible);
                }
            }
        }
        throw new AssertionError(mixin.name + " has no " + handler);
    }

    /**
     * Calls a method of the target as the game does: through what the mixin wraps it in, if it does.
     *
     * @param method the method's name, or its name and descriptor
     * @param config the configuration the mixin is listed in
     * @param target what the target's own method does here
     * @param arguments what it is called with
     * @return what comes of it
     */
    Object call(String method, String config, Operation<?> target, Object... arguments) {
        for (MethodNode handler : mixin.methods) {
            AnnotationNode wraps = annotation(handler.visibleAnnotations, "WrapMethod");
            if (wraps != null && ((List<?>) value(wraps, "method")).contains(method)) {
                placed(handler.name, config);
                Object[] passed = Arrays.copyOf(arguments, arguments.length + 1);
                passed[arguments.length] = target;
                return run(handler.name, passed);
            }
        }
        return target.call(arguments);
    }

    /** The callback Mixin would pass a handler, as cancellable as its annotation says. */
    CallbackInfo callback(String handler) {
        return new CallbackInfo(handler, cancellable(handler));
    }

    /** The callback Mixin would pass a handler of a method that returns something. */
    CallbackInfoReturnable<Object> returning(String handler, Object value) {
        return new CallbackInfoReturnable<>(handler, cancellable(handler), value);
    }

    private boolean cancellable(String handler) {
        return Boolean.TRUE.equals(value(injector(method(mixin, handler)), "cancellable"));
    }

    /**
     * Where Mixin would put a handler, having looked for it in the target: the mixin is listed for both sides in a
     * configuration, its target has the method, and the method makes the call it hooks.
     *
     * @param handler its name
     * @param config the configuration's file name
     * @return the target's simple name, the method and the point in it
     */
    String placed(String handler, String config) {
        String listed = text("/" + config);
        String simple = mixin.name.substring(mixin.name.lastIndexOf('/') + 1);
        String where = mixin.name.substring(0, mixin.name.lastIndexOf('/')).replace('/', '.');
        int both = listed.indexOf("\"mixins\"");
        if (!listed.contains("\"package\": \"" + where + "\"") || both < 0
                || !listed.substring(both, listed.indexOf(']', both)).contains("\"" + simple + "\"")) {
            throw new AssertionError(simple + " is not in " + config);
        }
        List<?> targets = (List<?>) value(annotation(mixin.invisibleAnnotations, "Mixin"), "value");
        ClassNode target = read(((Type) targets.get(0)).getClassName());
        AnnotationNode injector = injector(method(mixin, handler));
        String wanted = (String) ((List<?>) value(injector, "method")).get(0);
        MethodNode into = target.methods.stream()
                .filter(one -> wanted.equals(one.name) || wanted.equals(one.name + one.desc)).findFirst()
                .orElseThrow(() -> new AssertionError(target.name + " has no " + wanted));
        String place = target.name.substring(target.name.lastIndexOf('/') + 1) + "." + into.name;
        Object at = value(injector, "at");
        if (at == null) {
            return place;
        }
        AnnotationNode point = at instanceof List<?> several ? (AnnotationNode) several.get(0) : (AnnotationNode) at;
        String call = (String) value(point, "target");
        if (call == null) {
            return place + " " + value(point, "value");
        }
        for (var instruction : into.instructions) {
            if (instruction instanceof MethodInsnNode made
                    && call.equals("L" + made.owner + ";" + made.name + made.desc)) {
                return place + " " + value(point, "value") + " " + made.name;
            }
        }
        throw new AssertionError(place + " never calls " + call);
    }

    /** An object of a class, or of any subclass of an abstract one, whose constructor never ran. */
    static <T> T unmade(Class<T> type) {
        Class<?> concrete = type;
        if (java.lang.reflect.Modifier.isAbstract(type.getModifiers())) {
            String name = "staged/" + type.getSimpleName();
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, Type.getInternalName(type),
                    null);
            writer.visitEnd();
            concrete = new Definer().define(name.replace('/', '.'), writer.toByteArray());
        }
        try {
            return type.cast(UNSAFE.allocateInstance(concrete));
        } catch (InstantiationException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static void set(Object on, String name, Object value) {
        for (Class<?> type = on.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getName().equals(name)) {
                    if (value instanceof Boolean flag) {
                        UNSAFE.putBoolean(on, UNSAFE.objectFieldOffset(field), flag);
                    } else {
                        UNSAFE.putObject(on, UNSAFE.objectFieldOffset(field), value);
                    }
                    return;
                }
            }
        }
        throw new AssertionError(on.getClass() + " has no " + name);
    }

    private static MethodNode method(ClassNode in, String name) {
        return in.methods.stream().filter(method -> method.name.equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError(in.name + " has no " + name));
    }

    private static AnnotationNode injector(MethodNode handler) {
        for (String kind : List.of("Inject", "WrapOperation", "WrapMethod")) {
            AnnotationNode found = annotation(handler.visibleAnnotations, kind);
            if (found != null) {
                return found;
            }
        }
        throw new AssertionError(handler.name + " is put nowhere");
    }

    private static AnnotationNode annotation(FieldNode field, Class<?> type) {
        AnnotationNode seen = annotation(field.visibleAnnotations, type.getSimpleName());
        return seen != null ? seen : annotation(field.invisibleAnnotations, type.getSimpleName());
    }

    private static AnnotationNode annotation(List<AnnotationNode> among, String simpleName) {
        return among == null ? null : among.stream().filter(one -> one.desc.endsWith("/" + simpleName + ";"))
                .findFirst().orElse(null);
    }

    private static Object value(AnnotationNode annotation, String name) {
        for (int i = 0; annotation.values != null && i < annotation.values.size(); i += 2) {
            if (annotation.values.get(i).equals(name)) {
                return annotation.values.get(i + 1);
            }
        }
        return null;
    }

    private static ClassNode read(String name) {
        try (InputStream in = MixinStage.class.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        } catch (IOException failed) {
            throw new AssertionError(name, failed);
        }
    }

    private static String text(String resource) {
        try (InputStream in = MixinStage.class.getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException failed) {
            throw new AssertionError(resource, failed);
        }
    }

    private static sun.misc.Unsafe unsafe() {
        try {
            Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (sun.misc.Unsafe) field.get(null);
        } catch (ReflectiveOperationException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static final class Definer extends ClassLoader {

        private Definer() {
            super(MixinStage.class.getClassLoader());
        }

        private Class<?> define(String name, byte[] code) {
            return defineClass(name, code, 0, code.length);
        }
    }
}
