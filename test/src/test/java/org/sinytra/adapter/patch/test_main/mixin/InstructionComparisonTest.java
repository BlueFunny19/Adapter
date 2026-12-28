package org.sinytra.adapter.patch.test_main.mixin;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.objectweb.asm.Opcodes.H_INVOKESTATIC;
import static org.objectweb.asm.Opcodes.RETURN;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;

class InstructionComparisonTest {
    private static MethodNode method(AbstractInsnNode instruction) {
        var method = new MethodNode(0, "run", "()V", null, null);
        method.instructions.add(instruction);
        return method;
    }

    @Test
    void detectsDifferentConstants() {
        assertThrows(AssertionError.class, () -> MinecraftMixinPatchTest.assertInstructions(
                method(new LdcInsnNode(100)), method(new LdcInsnNode(200))));
    }

    private static MethodNode call(String target) {
        var bootstrap = new Handle(H_INVOKESTATIC, "Factory", "create", "()V", false);
        var implementation = new Handle(H_INVOKESTATIC, "Example", target, "()V", false);
        return method(new InvokeDynamicInsnNode("run", "()V", bootstrap, implementation));
    }

    @Test
    void detectsDifferentLambdaTargets() {
        assertThrows(AssertionError.class, () -> MinecraftMixinPatchTest.assertInstructions(call("a"), call("b")));
    }

    private static MethodNode lookup(int key, boolean useDefault) {
        var fallback = new LabelNode();
        var branch = new LabelNode();
        var method = method(new LookupSwitchInsnNode(fallback, new int[]{key},
                new LabelNode[]{useDefault ? fallback : branch}));
        method.instructions.add(branch);
        method.instructions.add(new InsnNode(RETURN));
        method.instructions.add(fallback);
        method.instructions.add(new InsnNode(RETURN));
        return method;
    }

    @Test
    void detectsDifferentSwitchKeysAndDestinations() {
        var expected = lookup(10, false);
        assertThrows(AssertionError.class,
                () -> MinecraftMixinPatchTest.assertInstructions(lookup(11, false), expected));
        assertThrows(AssertionError.class,
                () -> MinecraftMixinPatchTest.assertInstructions(lookup(10, true), expected));
    }
}
