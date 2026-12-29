package org.sinytra.adapter.pipeline.processor.relocate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.util.concurrent.atomic.AtomicLong;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.GeneratorAdapter;
import org.objectweb.asm.commons.Method;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import org.sinytra.adapter.model.TargetPair;

class RelocationGuardTest {
    private static Object createGuard(MethodInsnNode call) throws ReflectiveOperationException {
        var target = new ClassNode();
        target.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/Guard", null, "java/lang/Object", null);
        var ctor = new GeneratorAdapter(Opcodes.ACC_PUBLIC, new Method("<init>", "()V"), null, null, target);
        ctor.loadThis();
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.returnValue();
        ctor.endMethod();
        var depth = new FieldNode(Opcodes.ACC_PRIVATE, "active", "I", null, null);
        var origin = new MethodNode(Opcodes.ACC_PUBLIC, "source", "()V", null, null);
        target.fields.add(depth);
        target.methods.add(RelocationGenerator.generateIsActive(target, depth));
        target.methods
                .add(RelocationGenerator.generateGuardWrapper(new TargetPair(target, origin), call, 1, target, depth));

        var writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        target.accept(writer);
        byte[] bytes = writer.toByteArray();
        Class<?> type = new ClassLoader(RelocationGuardTest.class.getClassLoader()) {
            Class<?> load() {
                return defineClass("example.Guard", bytes, 0, bytes.length);
            }
        }.load();
        return type.getConstructor().newInstance();
    }

    @Test
    void nestedReturnsAndThrowsRestoreThePriorDepth() throws ReflectiveOperationException {
        var instance = createGuard(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/concurrent/atomic/AtomicLong",
                "addAndGet", "(J)J"));
        var active = instance.getClass().getMethod("active");
        var wrap = instance.getClass().getDeclaredMethod("active$wrap", AtomicLong.class, long.class, Operation.class);
        var receiver = new AtomicLong(21);
        wrap.setAccessible(true);
        var annotation = wrap.getAnnotation(WrapOperation.class);
        assertArrayEquals(new String[]{"source()V"}, annotation.method());
        assertEquals("Ljava/util/concurrent/atomic/AtomicLong;addAndGet(J)J", annotation.at()[0].target());
        assertEquals(1, annotation.at()[0].ordinal());

        Operation<Long> inner = args -> {
            assertTrue((boolean) assertDoesNotThrow(() -> active.invoke(instance)));
            assertArrayEquals(new Object[]{receiver, 21L}, args);
            return ((AtomicLong) args[0]).addAndGet((long) args[1]);
        };
        Operation<Long> outer = args -> {
            var result = assertDoesNotThrow(() -> wrap.invoke(instance, args[0], args[1], inner));
            assertTrue((boolean) assertDoesNotThrow(() -> active.invoke(instance)));
            return (long) result;
        };
        assertEquals(42L, wrap.invoke(instance, receiver, 21L, outer));
        assertFalse((boolean) active.invoke(instance));

        var failure = new IllegalStateException("operation failed");
        Operation<Long> fail = args -> {
            assertTrue((boolean) assertDoesNotThrow(() -> active.invoke(instance)));
            throw failure;
        };
        var thrown = assertThrows(InvocationTargetException.class, () -> wrap.invoke(instance, receiver, 21L, fail));
        assertSame(failure, thrown.getCause());
        assertFalse((boolean) active.invoke(instance));
    }

    @Test
    void staticVoidOperationHasNoReceiver() throws ReflectiveOperationException {
        var instance = createGuard(new MethodInsnNode(Opcodes.INVOKESTATIC, "example/Hook", "run", "(I)V"));
        var wrap = instance.getClass().getDeclaredMethod("active$wrap", int.class, Operation.class);
        wrap.setAccessible(true);
        int[] observed = {0};
        Operation<Void> operation = args -> {
            assertArrayEquals(new Object[]{7}, args);
            observed[0] += (int) args[0];
            return null;
        };
        wrap.invoke(instance, 7, operation);
        assertEquals(7, observed[0]);
        assertFalse((boolean) instance.getClass().getMethod("active").invoke(instance));
    }
}
