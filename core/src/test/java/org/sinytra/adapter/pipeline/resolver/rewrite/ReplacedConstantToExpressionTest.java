package org.sinytra.adapter.pipeline.resolver.rewrite;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.BIPUSH;
import static org.objectweb.asm.Opcodes.GETSTATIC;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.NOP;
import static org.objectweb.asm.Opcodes.RETURN;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

class ReplacedConstantToExpressionTest {
    private static MethodNode method(AbstractInsnNode... instructions) {
        var method = new MethodNode(ACC_STATIC, "update", "()V", null, null);
        for (var insn : instructions) {
            method.instructions.add(insn);
        }
        method.instructions.add(new InsnNode(RETURN));
        method.maxStack = 2;
        return method;
    }

    private static MethodInsnNode store(String name) {
        return new MethodInsnNode(INVOKESTATIC, "State", name, "(I)V");
    }

    private static AbstractInsnNode replacement(MethodNode dirty) {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, store("damage"));
        return ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE);
    }

    @Test
    void doesNotRedirectToAnUnrelatedCallWithTheSameOpcode() {
        var value = new MethodInsnNode(INVOKESTATIC, "Config", "read", "()I");
        assertNull(replacement(method(value, store("speed"))));
    }

    @Test
    void doesNotMistakeTheNextArgumentForTheConsumer() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new InsnNode(ICONST_1),
                new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "value", "I"), new InsnNode(ICONST_1),
                new MethodInsnNode(INVOKESTATIC, "State", "speed", "(II)V"));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void keepsAnExistingConstantAfterUnrelatedInsertion() {
        var value = new FieldInsnNode(GETSTATIC, "Config", "speed", "I");
        assertNull(replacement(method(value, store("speed"), new IntInsnNode(BIPUSH, 20), store("damage"))));
    }

    @Test
    void doesNotRedirectToAnExtraCallWithTheSameSignature() {
        var second = new IntInsnNode(BIPUSH, 20);
        var clean = method(new IntInsnNode(BIPUSH, 20), store("damage"), second, store("damage"));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "a", "I"), store("damage"),
                new FieldInsnNode(GETSTATIC, "Config", "b", "I"), store("damage"),
                new FieldInsnNode(GETSTATIC, "Config", "c", "I"), store("damage"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, second, Type.INT_TYPE));
    }

    @Test
    void repeatedBoundariesDoNotGiveAmbiguousCallsAnIdentity() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(boundary("start"), constant, store("damage"), boundary("end"));
        var dirty = method(boundary("start"), new FieldInsnNode(GETSTATIC, "Config", "c", "I"), store("damage"),
                boundary("end"), boundary("start"), new FieldInsnNode(GETSTATIC, "Config", "b", "I"), store("damage"),
                boundary("end"), new InsnNode(NOP));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    private static MethodInsnNode boundary(String name) {
        return new MethodInsnNode(INVOKESTATIC, "State", name, "()V");
    }

    @Test
    void keepsTheSecondConsumerWhenTheFirstHasDistinctUnchangedOperands() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(new InsnNode(ICONST_1), store("damage"), constant, store("damage"));
        var value = new FieldInsnNode(GETSTATIC, "Config", "b", "I");
        var dirty = method(new InsnNode(ICONST_1), store("damage"), value, store("damage"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void independentCallsSeparateOtherwiseIdenticalConsumers() {
        var second = new IntInsnNode(BIPUSH, 20);
        var clean = method(new IntInsnNode(BIPUSH, 20), store("damage"), new InsnNode(ICONST_1), store("start"),
                second, store("damage"), new InsnNode(ICONST_1), store("end"));
        var value = new FieldInsnNode(GETSTATIC, "Config", "b", "I");
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "a", "I"), store("damage"),
                new InsnNode(ICONST_1), store("start"), value, store("damage"), new InsnNode(ICONST_1), store("end"),
                new FieldInsnNode(GETSTATIC, "Config", "c", "I"), store("damage"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, second, Type.INT_TYPE));
    }

    @Test
    void selectsOnlyTheValueFeedingTheAlignedCall() {
        var unrelated = new MethodInsnNode(INVOKESTATIC, "Config", "read", "()I");
        var value = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        assertSame(value, replacement(method(unrelated, store("speed"), value, store("damage"))));
    }
}
