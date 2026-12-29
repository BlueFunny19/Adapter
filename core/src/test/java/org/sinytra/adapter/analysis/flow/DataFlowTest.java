package org.sinytra.adapter.analysis.flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.BIPUSH;
import static org.objectweb.asm.Opcodes.DUP;
import static org.objectweb.asm.Opcodes.IADD;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IF_ICMPLT;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.RETURN;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

class DataFlowTest {
    @Test
    void loopCarriedExpressionDoesNotHideTheOtherArgument() {
        var method = new MethodNode(ACC_STATIC, "loop", "()V", null, null);
        var start = new LabelNode();
        var constant = new InsnNode(ICONST_1);
        var sink = new MethodInsnNode(INVOKESTATIC, "Sink", "consume", "(II)V");
        method.instructions.add(new InsnNode(ICONST_0));
        method.instructions.add(start);
        method.instructions.add(new InsnNode(ICONST_1));
        method.instructions.add(new InsnNode(IADD));
        method.instructions.add(new InsnNode(DUP));
        method.instructions.add(new IntInsnNode(BIPUSH, 10));
        method.instructions.add(new JumpInsnNode(IF_ICMPLT, start));
        method.instructions.add(constant);
        method.instructions.add(sink);
        method.instructions.add(new InsnNode(RETURN));
        method.maxStack = 3;

        assertEquals(List.of(List.of(), List.of(constant)), DataFlow.of(method).findOperandExpressions(sink));
    }

    @Test
    void expandsSharedInputsOnceInEvaluationOrder() {
        var method = new MethodNode(ACC_STATIC, "doubleValue", "()V", null, null);
        var number = new InsnNode(ICONST_1);
        var copy = new InsnNode(DUP);
        var sum = new InsnNode(IADD);
        var sink = new MethodInsnNode(INVOKESTATIC, "Sink", "consume", "(I)V");
        method.instructions.add(number);
        method.instructions.add(copy);
        method.instructions.add(sum);
        method.instructions.add(sink);
        method.instructions.add(new InsnNode(RETURN));
        method.maxStack = 2;

        assertEquals(List.of(List.of(number, copy, sum)), DataFlow.of(method).findOperandExpressions(sink));
    }
}
