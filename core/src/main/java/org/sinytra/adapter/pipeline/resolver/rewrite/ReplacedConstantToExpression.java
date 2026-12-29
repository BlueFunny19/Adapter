package org.sinytra.adapter.pipeline.resolver.rewrite;

import static org.sinytra.adapter.model.constant.MixinAnnotationConstants.AT_VAL_CONST;
import static org.sinytra.adapter.model.constant.MixinAnnotationConstants.AT_VAL_FIELD;
import static org.sinytra.adapter.model.constant.MixinAnnotationConstants.AT_VAL_INVOKE;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.SourceInterpreter;
import org.objectweb.asm.tree.analysis.SourceValue;

import org.sinytra.adapter.analysis.compare.MethodAlignment;
import org.sinytra.adapter.analysis.flow.DataFlow;
import org.sinytra.adapter.analysis.injection.InjectionQuery;
import org.sinytra.adapter.model.TargetPair;
import org.sinytra.adapter.model.ann.AtData;
import org.sinytra.adapter.model.ann.ConstantData;
import org.sinytra.adapter.model.config.Configurations;
import org.sinytra.adapter.model.config.key.MixinKeys;
import org.sinytra.adapter.model.constant.MixinAnnotations;
import org.sinytra.adapter.pipeline.Recipe;
import org.sinytra.adapter.pipeline.ctx.MixinContext;
import org.sinytra.adapter.pipeline.injector.MixinTypes;
import org.sinytra.adapter.util.OpcodeUtil;

public final class ReplacedConstantToExpression implements RewriteRule {
    private static final int LOCAL = -1;

    private record Use(AbstractInsnNode consumer, int operand) {
    }

    private record Definition(AbstractInsnNode clean, AbstractInsnNode dirty) {
    }

    private static final class Parameter extends VarInsnNode {
        private final Type type;
        private final boolean receiver;

        private Parameter(int slot, Type type, boolean receiver) {
            super(type.getOpcode(Opcodes.ILOAD), slot);
            this.type = type;
            this.receiver = receiver;
        }
    }

    private static final class RewriteSources extends SourceInterpreter {
        private RewriteSources() {
            super(Opcodes.ASM9);
        }

        @Override
        public SourceValue newParameterValue(boolean isInstanceMethod, int local, Type type) {
            // An incoming parameter must remain distinguishable from a later store at a merge.
            return new SourceValue(type.getSize(), new Parameter(local, type, isInstanceMethod && local == 0));
        }

        @Override
        public SourceValue copyOperation(AbstractInsnNode insn, SourceValue value) {
            // Preserve the provenance of each output, including both copies of a DUP.
            return isStackCopy(insn) ? value : super.copyOperation(insn, value);
        }
    }

    @Nullable
    @Override
    public Rewrite apply(MixinContext context, Recipe recipe) {
        TargetPair cleanTarget = recipe.getCleanTarget();
        TargetPair dirtyTarget = recipe.getDirtyTarget();

        if (cleanTarget == null || dirtyTarget == null || !targetsConstant(recipe)
                || recipe.clean().getProperty(MixinKeys.SLICES).map(slices -> !slices.isEmpty()).orElse(false)) {
            return null;
        }

        AbstractInsnNode cleanConstant = context.injections().resolve(cleanTarget);
        if (cleanConstant == null) {
            return null;
        }
        AbstractInsnNode replacement = findReplacement(cleanTarget.methodNode(), dirtyTarget.methodNode(),
                cleanConstant, Type.getReturnType(context.methodNode().desc));
        if (replacement == null) {
            return null;
        }
        AtData at = replacement instanceof FieldInsnNode field
                ? AtData.create(AT_VAL_FIELD,
                        Type.getObjectType(field.owner).getDescriptor() + field.name + ":" + field.desc)
                : AtData.create(AT_VAL_INVOKE, (MethodInsnNode) replacement);
        List<AbstractInsnNode> selected = context.injections().find(dirtyTarget, InjectionQuery.of(at));
        int ordinal = selected.indexOf(replacement);
        if (ordinal == -1) {
            return null;
        }

        return new Rewrite.Replace(
                Configurations.changeMixinType(
                        recipe.dirty(), MixinAnnotations.MODIFY_EXPR_VAL,
                        MixinTypes.MODIFY_EXPR_VAL.getConfigurationTemplate(),
                        selected.size() > 1 ? at.withOrdinal(ordinal) : at));
    }

    @Nullable
    static AbstractInsnNode findReplacement(MethodNode clean, MethodNode dirty, AbstractInsnNode constant, Type type) {
        DataFlow cleanFlow = DataFlow.withSourceInterpreter(clean, new RewriteSources());
        List<Use> uses = stackUses(cleanFlow, constant);
        if (uses == null || uses.isEmpty()) {
            return null;
        }

        DataFlow dirtyFlow = DataFlow.withSourceInterpreter(dirty, new RewriteSources());
        MethodAlignment alignment = MethodAlignment.alignConsumers(cleanFlow, dirtyFlow);
        Use first = uses.getFirst();
        AbstractInsnNode aligned = resolveStackConsumer(alignment, first.consumer());
        if (aligned == null) {
            return null;
        }

        var operands = dirtyFlow.operands(aligned);
        if (first.operand() >= operands.size()) {
            return null;
        }
        var sources = operands.get(first.operand()).insns;
        if (sources.size() != 1) {
            return null;
        }

        AbstractInsnNode candidate = sources.iterator().next();
        if (!type.equals(getProducedType(candidate)) || !alignment.findDirtyAround(constant).contains(candidate)) {
            return null;
        }

        var matcher = new UseMatcher(cleanFlow, dirtyFlow, alignment, new Definition(constant, candidate));
        return matcher.matches(uses) ? candidate : null;
    }

    @Nullable
    private static AbstractInsnNode resolveStackConsumer(MethodAlignment alignment, AbstractInsnNode insn) {
        // Shuffle identity is established by checking its inputs and all subsequent uses of the copies.
        return isStackCopy(insn) ? alignment.resolve(insn) : alignment.resolveUniqueConsumer(insn);
    }

    private static boolean isStackCopy(AbstractInsnNode insn) {
        int opcode = insn.getOpcode();
        return opcode >= Opcodes.DUP && opcode <= Opcodes.SWAP;
    }

    private static boolean isNumericTransform(AbstractInsnNode insn) {
        int opcode = insn.getOpcode();
        // Primitive arithmetic, bitwise operations, conversions, and comparisons produce new stack values.
        return (opcode >= Opcodes.IADD && opcode <= Opcodes.LXOR)
                || (opcode >= Opcodes.I2L && opcode <= Opcodes.DCMPG);
    }

    private record UseMatcher(DataFlow clean, DataFlow dirty, MethodAlignment alignment, Definition replacement) {
        private boolean matches(List<Use> cleanUses) {
            var pending = new ArrayDeque<Definition>();
            var scheduled = new HashSet<AbstractInsnNode>();
            var checkedInputs = new HashSet<AbstractInsnNode>();
            if (!matchUses(cleanUses, stackUses(this.dirty, this.replacement.dirty()), pending, scheduled,
                    checkedInputs)) {
                return false;
            }
            while (!pending.isEmpty()) {
                Definition definition = pending.removeFirst();
                AbstractInsnNode from = definition.clean();
                AbstractInsnNode to = definition.dirty();
                boolean local = from instanceof IincInsnNode || OpcodeUtil.isStoreOpcode(from.getOpcode());
                List<Use> before = local ? localUses(this.clean, from) : stackUses(this.clean, from);
                List<Use> after = local ? localUses(this.dirty, to) : stackUses(this.dirty, to);
                if ((!local && before != null && before.isEmpty())
                        || !matchUses(before, after, pending, scheduled, checkedInputs)) {
                    return false;
                }
            }
            return true;
        }

        private boolean matchUses(@Nullable List<Use> before, @Nullable List<Use> after,
                ArrayDeque<Definition> pending, Set<AbstractInsnNode> scheduled, Set<AbstractInsnNode> checkedInputs) {
            if (before == null || after == null || before.size() != after.size()) {
                return false;
            }
            AbstractInsnNode previous = null;
            for (int i = 0; i < before.size(); i++) {
                Use cleanUse = before.get(i);
                Use dirtyUse = after.get(i);
                AbstractInsnNode from = cleanUse.consumer();
                AbstractInsnNode to = dirtyUse.consumer();
                if (cleanUse.operand() != dirtyUse.operand()) {
                    return false;
                }
                if (from != previous) {
                    if (!this.alignment.isInOrderMatch(from, to)) {
                        return false;
                    }
                    if (cleanUse.operand() == LOCAL) {
                        if (!sameLocalInput(from, to, checkedInputs)) {
                            return false;
                        }
                    } else if (resolveStackConsumer(this.alignment, from) != to
                            || !sameInputs(from, to, checkedInputs)) {
                        return false;
                    }
                    if ((from instanceof VarInsnNode || from instanceof IincInsnNode || isNumericTransform(from))
                            && scheduled.add(from)) {
                        pending.addLast(new Definition(from, to));
                    }
                    previous = from;
                } else if (to != after.get(i - 1).consumer()) {
                    return false;
                }
            }
            return true;
        }

        private boolean sameInputs(AbstractInsnNode from, AbstractInsnNode to, Set<AbstractInsnNode> checked) {
            var before = this.clean.operands(from);
            var after = this.dirty.operands(to);
            if (before.size() != after.size()) {
                return false;
            }
            for (int i = 0; i < before.size(); i++) {
                if (!sameSource(before.get(i), after.get(i), checked)) {
                    return false;
                }
            }
            return true;
        }

        private boolean sameSource(SourceValue before, SourceValue after, Set<AbstractInsnNode> checked) {
            if (before.getSize() != after.getSize() || before.insns.size() != 1 || after.insns.size() != 1) {
                return false;
            }
            return sameDefinition(before.insns.iterator().next(), after.insns.iterator().next(), checked);
        }

        private boolean sameLocalInput(AbstractInsnNode from, AbstractInsnNode to, Set<AbstractInsnNode> checked) {
            int slot = from instanceof VarInsnNode load ? load.var : ((IincInsnNode) from).var;
            var before = this.clean.frame(from).getLocal(slot);
            var after = this.dirty.frame(to).getLocal(slot);
            if (before.insns.size() == 1) {
                return sameSource(before, after, checked);
            }
            // A loop counter can reach a read from its initializer or from the previous iteration.
            // Verify both definitions, not arbitrary joins of different stores or parameters.
            if (!isLoopCounter(this.clean, before) || !isLoopCounter(this.dirty, after)) {
                return false;
            }
            for (var source : before.insns) {
                var paired = this.alignment.resolve(source);
                if (paired == null || !after.insns.contains(paired) || !sameDefinition(source, paired, checked)) {
                    return false;
                }
            }
            return true;
        }

        private static boolean isLoopCounter(DataFlow flow, SourceValue value) {
            if (value.insns.size() != 2) {
                return false;
            }
            boolean initialized = false;
            boolean updated = false;
            for (var source : value.insns) {
                if (source.getOpcode() == Opcodes.ISTORE) {
                    initialized = true;
                } else if (source instanceof IincInsnNode update) {
                    updated = flow.frame(update).getLocal(update.var).insns.equals(value.insns);
                }
            }
            return initialized && updated;
        }

        private boolean sameDefinition(AbstractInsnNode from, AbstractInsnNode to, Set<AbstractInsnNode> checked) {
            if (from == this.replacement.clean()) {
                return to == this.replacement.dirty();
            }
            if (from instanceof Parameter lhs && to instanceof Parameter rhs) {
                return lhs.var == rhs.var && lhs.receiver == rhs.receiver && lhs.type.equals(rhs.type);
            }
            if (!this.alignment.isInOrderMatch(from, to)) {
                return false;
            }
            if (!checked.add(from)) {
                return true;
            }
            if (from instanceof IincInsnNode || OpcodeUtil.isLoadOpcode(from.getOpcode())) {
                return sameLocalInput(from, to, checked);
            }
            return sameInputs(from, to, checked);
        }
    }

    private static List<Use> localUses(DataFlow flow, AbstractInsnNode definition) {
        int slot = definition instanceof VarInsnNode store ? store.var : ((IincInsnNode) definition).var;
        var uses = new ArrayList<Use>();
        for (AbstractInsnNode insn : flow.method().instructions) {
            boolean readsSlot = switch (insn) {
                case VarInsnNode load -> load.var == slot && OpcodeUtil.isLoadOpcode(load.getOpcode());
                case IincInsnNode increment -> increment.var == slot;
                default -> false;
            };
            if (readsSlot) {
                var frame = flow.frame(insn);
                if (frame != null && frame.getLocal(slot).insns.contains(definition)) {
                    uses.add(new Use(insn, LOCAL));
                }
            }
        }
        return uses;
    }

    @Nullable
    private static List<Use> stackUses(DataFlow flow, AbstractInsnNode producer) {
        var uses = new ArrayList<Use>();
        boolean crossedTarget = false;
        for (AbstractInsnNode insn = producer.getNext(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LabelNode label && flow.isBranchTarget(label)) {
                crossedTarget = true;
            }
            if (insn.getOpcode() < 0) {
                continue;
            }

            var frame = flow.frame(insn);
            if (frame == null) {
                break;
            }
            int first = 0;
            while (first < frame.getStackSize() && !frame.getStack(first).insns.contains(producer)) {
                first++;
            }
            if (first == frame.getStackSize()) {
                break;
            }
            if (crossedTarget) {
                return null;
            }

            var operands = flow.operands(insn);
            for (int i = 0; i < operands.size(); i++) {
                var sources = operands.get(i).insns;
                if (sources.contains(producer)) {
                    if (sources.size() != 1) {
                        return null;
                    }
                    uses.add(new Use(insn, i));
                }
            }
            if (DataFlow.endsBasicBlock(insn)) {
                // A comparison may consume the value, but no copy may survive on either edge.
                return first < frame.getStackSize() - operands.size() ? null : uses;
            }
        }
        return uses;
    }

    private static boolean targetsConstant(Recipe recipe) {
        AtData at = recipe.clean().getAtData();
        if (at != null) {
            return AT_VAL_CONST.equals(at.getValue()) && at.getProperty(AtData.Keys.SHIFT).isEmpty();
        }
        ConstantData constant = recipe.clean().getProperty(MixinKeys.TARGET_CONSTANT).orElse(null);
        return constant != null && constant.getProperty(ConstantData.Keys.SLICE).isEmpty();
    }

    @Nullable
    private static Type getProducedType(AbstractInsnNode insn) {
        if (insn instanceof FieldInsnNode field
                && (field.getOpcode() == Opcodes.GETFIELD || field.getOpcode() == Opcodes.GETSTATIC)) {
            return Type.getType(field.desc);
        }
        if (insn instanceof MethodInsnNode call && !call.name.equals("<init>")) {
            return Type.getReturnType(call.desc);
        }
        return null;
    }
}
