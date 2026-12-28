package org.sinytra.adapter.pipeline.resolver.rewrite;

import static org.sinytra.adapter.model.constant.MixinAnnotationConstants.AT_VAL_CONST;
import static org.sinytra.adapter.model.constant.MixinAnnotationConstants.AT_VAL_FIELD;
import static org.sinytra.adapter.model.constant.MixinAnnotationConstants.AT_VAL_INVOKE;

import java.util.List;

import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import org.sinytra.adapter.analysis.InsnTraversal;
import org.sinytra.adapter.analysis.compare.InsnComparator;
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

public final class ReplacedConstantToExpression implements RewriteRule {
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
        AbstractInsnNode consumer = nextReal(constant);
        if (consumer == null) {
            return null;
        }

        MethodAlignment alignment = MethodAlignment.align(clean, dirty);
        AbstractInsnNode aligned = alignment.resolveUniqueConsumer(consumer);
        if (aligned == null || !InsnComparator.insnEqual(consumer, aligned)) {
            return null;
        }

        // An identical opcode elsewhere in the changed region may feed an unrelated call or field.
        for (AbstractInsnNode candidate : alignment.findDirtyAround(constant)) {
            if (type.equals(getProducedType(candidate)) && nextReal(candidate) == aligned
                    && consumesTop(clean, consumer, constant) && consumesTop(dirty, aligned, candidate)) {
                return candidate;
            }
        }
        return null;
    }

    // The following instruction may just push another argument, or merge values from other branches.
    private static boolean consumesTop(MethodNode method, AbstractInsnNode consumer, AbstractInsnNode producer) {
        var operands = DataFlow.of(method).operands(consumer);
        if (operands.isEmpty()) {
            return false;
        }
        var sources = operands.getLast().insns;
        return sources.size() == 1 && sources.contains(producer);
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

    @Nullable
    private static AbstractInsnNode nextReal(AbstractInsnNode insn) {
        return InsnTraversal.find(insn, InsnTraversal.FORWARD, i -> i.getOpcode() >= 0);
    }
}
