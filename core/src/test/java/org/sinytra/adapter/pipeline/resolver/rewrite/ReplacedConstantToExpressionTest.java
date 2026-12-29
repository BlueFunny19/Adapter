package org.sinytra.adapter.pipeline.resolver.rewrite;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.objectweb.asm.Opcodes.BIPUSH;
import static org.objectweb.asm.Opcodes.DUP;
import static org.objectweb.asm.Opcodes.GETSTATIC;
import static org.objectweb.asm.Opcodes.GOTO;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.IF_ICMPGT;
import static org.objectweb.asm.Opcodes.IF_ICMPLE;
import static org.objectweb.asm.Opcodes.ILOAD;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.INVOKEVIRTUAL;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.ISUB;
import static org.objectweb.asm.Opcodes.LCONST_0;
import static org.objectweb.asm.Opcodes.LCONST_1;
import static org.objectweb.asm.Opcodes.NOP;
import static org.objectweb.asm.Opcodes.PUTSTATIC;
import static org.objectweb.asm.Opcodes.RETURN;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

class ReplacedConstantToExpressionTest {
    private static MethodNode method(AbstractInsnNode... instructions) {
        return method("()V", instructions);
    }

    private static MethodNode method(String desc, AbstractInsnNode... instructions) {
        var method = new MethodNode(ACC_STATIC, "update", desc, null, null);
        for (var insn : instructions) {
            method.instructions.add(insn);
        }
        if (desc.endsWith("V")) {
            method.instructions.add(new InsnNode(RETURN));
        }
        method.maxStack = 2;
        method.maxLocals = 2;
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
    void rewritesTheFirstArgumentOfTheSameConsumer() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new LabelNode(), new InsnNode(ICONST_1),
                new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));
        var value = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var dirty = method(value, new LabelNode(), new InsnNode(ICONST_1),
                new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void distinguishesTheReplacementFromAnUnchangedIdenticalFieldRead() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), constant,
                new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));
        var first = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var second = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var dirty = method(first, second, new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));

        assertSame(second, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void doesNotRedirectToADifferentArgumentOfTheSameConsumer() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new InsnNode(ICONST_1),
                new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));
        var value = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var dirty = method(new InsnNode(ICONST_0), value,
                new MethodInsnNode(INVOKESTATIC, "State", "damage", "(II)V"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void doesNotRedirectToABranchDependentValue() {
        var alternative = new LabelNode();
        var join = new LabelNode();
        var dirty = method(new InsnNode(ICONST_0), new JumpInsnNode(IFEQ, alternative),
                new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), new JumpInsnNode(GOTO, join),
                alternative, new FieldInsnNode(GETSTATIC, "Config", "fallback", "I"), join, store("damage"));

        assertNull(replacement(dirty));
    }

    @Test
    void doesNotFollowAValueAcrossABranchEvenWhenTheProducerIsUnique() {
        var join = new LabelNode();
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "damage", "I"),
                new InsnNode(ICONST_0), new JumpInsnNode(IFEQ, join), new InsnNode(NOP), join, store("damage"));

        assertNull(replacement(dirty));
    }

    @Test
    void doesNotRedirectToAValueAlsoUsedByAnotherConsumer() {
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), new InsnNode(DUP),
                new VarInsnNode(ISTORE, 0), store("damage"));

        assertNull(replacement(dirty));
    }

    @Test
    void doesNotRedirectToAStoreInADifferentLocalSlot() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), new VarInsnNode(ISTORE, 1));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void ignoresAnUnrelatedLaterStoreInADifferentLocalSlot() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0));
        var value = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var dirty = method(value, new VarInsnNode(ISTORE, 0), new InsnNode(ICONST_1), new VarInsnNode(ISTORE, 1));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void ignoresAnUnrelatedEarlierStoreInADifferentLocalSlot() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0));
        var value = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var dirty = method(new InsnNode(ICONST_1), new VarInsnNode(ISTORE, 1), value, new VarInsnNode(ISTORE, 0));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void doesNotReplaceAnUnrelatedValueWhenTheOriginalSlotIsReused() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0), new VarInsnNode(ILOAD, 0), store("damage"));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "speed", "I"), new VarInsnNode(ISTORE, 0),
                new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), new VarInsnNode(ISTORE, 1),
                new VarInsnNode(ILOAD, 1), store("damage"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void rejectsReusedSlotWithTheSameArithmeticButADifferentConsumer() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0), new InsnNode(ICONST_1),
                new VarInsnNode(ILOAD, 0), new InsnNode(ISUB), store("right"));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "left", "I"), new VarInsnNode(ISTORE, 0),
                new InsnNode(ICONST_1), new VarInsnNode(ILOAD, 0), new InsnNode(ISUB), store("left"),
                new FieldInsnNode(GETSTATIC, "Config", "right", "I"), new VarInsnNode(ISTORE, 1),
                new InsnNode(ICONST_1), new VarInsnNode(ILOAD, 1), new InsnNode(ISUB), store("right"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void followsAnUnchangedArithmeticResultButRejectsAnAddedConsumerOfItsCopy() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0), new InsnNode(ICONST_1),
                new VarInsnNode(ILOAD, 0), new InsnNode(ISUB), store("damage"));
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var equivalent = method(value, new VarInsnNode(ISTORE, 0), new InsnNode(ICONST_1),
                new VarInsnNode(ILOAD, 0), new InsnNode(ISUB), store("damage"));
        var addedConsumer = method(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"),
                new VarInsnNode(ISTORE, 0), new InsnNode(ICONST_1), new VarInsnNode(ILOAD, 0), new InsnNode(ISUB),
                new InsnNode(DUP), store("telemetry"), store("damage"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, equivalent, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, addedConsumer, constant, Type.INT_TYPE));
    }

    @Test
    void preservesLoopCarriedArithmeticOnlyWhenTheUpdateAndConsumersMatch() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = countdown(constant, -10, false);
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var equivalent = countdown(value, -10, false);
        var differentStep = countdown(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), -1, false);
        var addedUse = countdown(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), -10, true);

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, equivalent, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, differentStep, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, addedUse, constant, Type.INT_TYPE));
    }

    private static MethodNode countdown(AbstractInsnNode limit, int step, boolean telemetry) {
        var loop = new LabelNode();
        var method = method("(I)V", new VarInsnNode(ILOAD, 0), limit, new InsnNode(ISUB), new VarInsnNode(ISTORE, 1),
                loop, new VarInsnNode(ILOAD, 1), store("damage"), new IincInsnNode(1, step),
                new VarInsnNode(ILOAD, 1), new InsnNode(ICONST_0), new JumpInsnNode(IF_ICMPGT, loop));
        if (telemetry) {
            method.instructions.insert(loop, store("telemetry"));
            method.instructions.insert(loop, new VarInsnNode(ILOAD, 1));
        }
        return method;
    }

    @Test
    void rejectsReusedSlotWhenTheOriginalValueFeedsAnIncrement() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0), new IincInsnNode(0, 10),
                new VarInsnNode(ILOAD, 0), store("right"));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "left", "I"), new VarInsnNode(ISTORE, 0),
                new VarInsnNode(ILOAD, 0), store("left"),
                new FieldInsnNode(GETSTATIC, "Config", "right", "I"), new VarInsnNode(ISTORE, 1),
                new IincInsnNode(1, 10), new VarInsnNode(ILOAD, 1), store("right"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void rejectsAnAddedReadOfTheSameStore() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0), new VarInsnNode(ILOAD, 0), store("damage"));
        var dirty = method(new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), new VarInsnNode(ISTORE, 0),
                new VarInsnNode(ILOAD, 0), store("damage"), new VarInsnNode(ILOAD, 0), store("telemetry"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void rejectsAStoreThatReachesAReadAlongOnlyOneBranch() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method("(IZ)V", constant, new VarInsnNode(ISTORE, 0), new VarInsnNode(ILOAD, 0), store("damage"));
        var join = new LabelNode();
        var dirty = method("(IZ)V", new VarInsnNode(ILOAD, 1), new JumpInsnNode(IFEQ, join),
                new FieldInsnNode(GETSTATIC, "Config", "damage", "I"), new VarInsnNode(ISTORE, 0),
                join, new VarInsnNode(ILOAD, 0), store("damage"));

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void acceptsAnUnchangedIncrementButRejectsAChangedIncrementOrAddedRead() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method("()I", constant, new VarInsnNode(ISTORE, 0), new IincInsnNode(0, 1),
                new VarInsnNode(ILOAD, 0), new InsnNode(IRETURN));
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var dirty = method("()I", value, new VarInsnNode(ISTORE, 0), new IincInsnNode(0, 1),
                new VarInsnNode(ILOAD, 0), new InsnNode(IRETURN));
        var differentAmount = method("()I", new FieldInsnNode(GETSTATIC, "Config", "limit", "I"),
                new VarInsnNode(ISTORE, 0), new IincInsnNode(0, 2), new VarInsnNode(ILOAD, 0), new InsnNode(IRETURN));
        var addedRead = method("()I", new FieldInsnNode(GETSTATIC, "Config", "limit", "I"),
                new VarInsnNode(ISTORE, 0), new IincInsnNode(0, 1), new VarInsnNode(ILOAD, 0), store("telemetry"),
                new VarInsnNode(ILOAD, 0), new InsnNode(IRETURN));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, differentAmount, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, addedRead, constant, Type.INT_TYPE));
    }

    @Test
    void acceptsAnUnchangedDupButRejectsChangingTheConsumerOfACopy() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method("()I", constant, new InsnNode(DUP), new FieldInsnNode(PUTSTATIC, "State", "limit", "I"),
                new InsnNode(IRETURN));
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var dirty = method("()I", value, new InsnNode(DUP), new FieldInsnNode(PUTSTATIC, "State", "limit", "I"),
                new InsnNode(IRETURN));
        var differentConsumer = method("()I", new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), new InsnNode(DUP),
                new FieldInsnNode(PUTSTATIC, "State", "telemetry", "I"), new InsnNode(IRETURN));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, differentConsumer, constant, Type.INT_TYPE));
    }

    @Test
    void followsTheUnchangedLocalToItsOriginalConsumer() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(constant, new VarInsnNode(ISTORE, 0), new VarInsnNode(ILOAD, 0), store("damage"));
        var value = new FieldInsnNode(GETSTATIC, "Config", "damage", "I");
        var dirty = method(value, new VarInsnNode(ISTORE, 0),
                new FieldInsnNode(GETSTATIC, "Config", "speed", "I"), new VarInsnNode(ISTORE, 1),
                new VarInsnNode(ILOAD, 0), store("damage"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void requiresTheReceiverAndTheWideArgumentToStayAligned() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method("(LState;LState;)V",
                new VarInsnNode(ALOAD, 0), constant, new InsnNode(LCONST_0), hitWithWideArgument());
        clean.maxStack = 4;
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var equivalent = wideCall(value, 0, LCONST_0);
        var changedReceiver = wideCall(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), 1, LCONST_0);
        var changedArgument = wideCall(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), 0, LCONST_1);
        var changedBoth = wideCall(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), 1, LCONST_1);

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, equivalent, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, changedReceiver, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, changedArgument, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, changedBoth, constant, Type.INT_TYPE));
    }

    private static MethodNode wideCall(FieldInsnNode value, int receiver, int wideConstant) {
        var dirty = method("(LState;LState;)V", new FieldInsnNode(GETSTATIC, "Config", "limit", "I"),
                new MethodInsnNode(INVOKESTATIC, "Audit", "observe", "(I)V"),
                new VarInsnNode(ALOAD, receiver), value, new InsnNode(wideConstant), hitWithWideArgument());
        dirty.maxStack = 4;
        return dirty;
    }

    private static MethodInsnNode hitWithWideArgument() {
        return new MethodInsnNode(INVOKEVIRTUAL, "State", "hit", "(IJ)V");
    }

    @Test
    void rejectsAChangedReceiverDefinitionEvenWhenTheLoadStillUsesTheSameSlot() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method("(LState;LState;)V", new VarInsnNode(ALOAD, 0), new VarInsnNode(ASTORE, 2),
                new VarInsnNode(ALOAD, 2), constant, hit());
        var dirty = method("(LState;LState;)V", new VarInsnNode(ALOAD, 1), new VarInsnNode(ASTORE, 2),
                new VarInsnNode(ALOAD, 2), new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), hit());
        clean.maxLocals = dirty.maxLocals = 3;

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void differentReceiversDoNotCreateFalseAnchors() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = method(new VarInsnNode(ALOAD, 0), constant, hit(),
                new VarInsnNode(ALOAD, 1), new InsnNode(ICONST_1), hit());
        var dirty = method(
                new VarInsnNode(ALOAD, 2), new FieldInsnNode(GETSTATIC, "Config", "extra", "I"), hit(),
                new VarInsnNode(ALOAD, 2), new InsnNode(ICONST_1), hit(),
                new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETSTATIC, "Config", "a", "I"), hit(),
                new VarInsnNode(ALOAD, 1), new FieldInsnNode(GETSTATIC, "Config", "b", "I"), hit());
        clean.desc = dirty.desc = "(LState;LState;LState;)V";
        clean.maxLocals = dirty.maxLocals = 3;

        assertNull(ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    private static MethodInsnNode hit() {
        return new MethodInsnNode(INVOKEVIRTUAL, "State", "hit", "(I)V");
    }

    @Test
    void rewritesTheLimitConsumedByAComparisonJump() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var cleanEnd = new LabelNode();
        var clean = method(new InsnNode(ICONST_0), constant, new JumpInsnNode(IF_ICMPGT, cleanEnd),
                boundary("reset"), cleanEnd);
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var dirtyEnd = new LabelNode();
        var dirty = method(new InsnNode(ICONST_0), value, new JumpInsnNode(IF_ICMPGT, dirtyEnd),
                boundary("reset"), dirtyEnd);

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
    }

    @Test
    void allowsAnInsertionBeforeTheOriginalFallthroughButNotANewSuccessor() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var cleanEnd = new LabelNode();
        var clean = method("(I)V", new VarInsnNode(ILOAD, 0), constant, new JumpInsnNode(IF_ICMPLE, cleanEnd),
                boundary("damage"), cleanEnd, boundary("finish"));

        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var dirtyEnd = new LabelNode();
        var dirty = method("(I)V", new VarInsnNode(ILOAD, 0), value, new JumpInsnNode(IF_ICMPLE, dirtyEnd),
                new MethodInsnNode(INVOKESTATIC, "Audit", "trace", "()V"), boundary("damage"), dirtyEnd,
                boundary("finish"));

        var shiftedTarget = new LabelNode();
        var shifted = method("(I)V", new VarInsnNode(ILOAD, 0), new FieldInsnNode(GETSTATIC, "Config", "limit", "I"),
                new JumpInsnNode(IF_ICMPLE, shiftedTarget), boundary("damage"), boundary("finish"), shiftedTarget);

        var originalDamage = new LabelNode();
        var differentEnd = new LabelNode();
        var splitFallthrough = method("(I)V", new VarInsnNode(ILOAD, 0),
                new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), new JumpInsnNode(IF_ICMPLE, differentEnd),
                new MethodInsnNode(INVOKESTATIC, "Audit", "trace", "()V"), new JumpInsnNode(GOTO, originalDamage),
                originalDamage, boundary("damage"), differentEnd, boundary("finish"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, dirty, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, shifted, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, splitFallthrough, constant, Type.INT_TYPE));
    }

    @Test
    void acceptsAnEquivalentJumpTrampolineButRejectsChangingItsDestination() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var clean = guardedRepair(constant, false);
        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var equivalent = guardedRepair(value, false);
        var retargeted = guardedRepair(new FieldInsnNode(GETSTATIC, "Config", "limit", "I"), true);

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, equivalent, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, retargeted, constant, Type.INT_TYPE));
    }

    private static MethodNode guardedRepair(AbstractInsnNode limit, boolean retarget) {
        var repair = new LabelNode();
        var skip = new LabelNode();
        var end = new LabelNode();
        return method("(I)V", new VarInsnNode(ILOAD, 0), limit, new JumpInsnNode(IF_ICMPLE, skip),
                repair, boundary("repair"), new JumpInsnNode(GOTO, end),
                skip, new JumpInsnNode(GOTO, retarget ? repair : end), end, boundary("finish"));
    }

    @Test
    void checksTheFallthroughJumpDestinationAfterAnInsertion() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var cleanRepair = new LabelNode();
        var cleanEnd = new LabelNode();
        var clean = method("(I)V", new VarInsnNode(ILOAD, 0), constant, new JumpInsnNode(IF_ICMPLE, cleanRepair),
                new JumpInsnNode(GOTO, cleanEnd), cleanRepair, boundary("repair"), cleanEnd, boundary("finish"));

        var value = new FieldInsnNode(GETSTATIC, "Config", "limit", "I");
        var dirtyRepair = new LabelNode();
        var dirtyEnd = new LabelNode();
        var equivalent = method("(I)V", new VarInsnNode(ILOAD, 0), value, new JumpInsnNode(IF_ICMPLE, dirtyRepair),
                boundary("trace"), new JumpInsnNode(GOTO, dirtyEnd), dirtyRepair, boundary("repair"),
                dirtyEnd, boundary("finish"));

        var changedRepair = new LabelNode();
        var changedEnd = new LabelNode();
        var retargeted = method("(I)V", new VarInsnNode(ILOAD, 0), new FieldInsnNode(GETSTATIC, "Config", "limit", "I"),
                new JumpInsnNode(IF_ICMPLE, changedRepair), boundary("trace"), new JumpInsnNode(GOTO, changedRepair),
                changedRepair, boundary("repair"), changedEnd, boundary("finish"));

        assertSame(value, ReplacedConstantToExpression.findReplacement(clean, equivalent, constant, Type.INT_TYPE));
        assertNull(ReplacedConstantToExpression.findReplacement(clean, retargeted, constant, Type.INT_TYPE));
    }

    @Test
    void rejectsAComparisonGuardingADifferentBranch() {
        var constant = new IntInsnNode(BIPUSH, 20);
        var cleanEnd = new LabelNode();
        var clean = method(new InsnNode(ICONST_0), constant, new JumpInsnNode(IF_ICMPGT, cleanEnd),
                boundary("right"), cleanEnd);
        var next = new LabelNode();
        var right = new LabelNode();
        var dirty = method(new InsnNode(ICONST_0), new FieldInsnNode(GETSTATIC, "Config", "left", "I"),
                new JumpInsnNode(IF_ICMPGT, next), boundary("left"), next, new InsnNode(ICONST_0),
                new FieldInsnNode(GETSTATIC, "Config", "right", "I"), new JumpInsnNode(IF_ICMPLE, right),
                new InsnNode(RETURN), right, boundary("right"));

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
