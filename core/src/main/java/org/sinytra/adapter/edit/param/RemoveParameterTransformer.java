package org.sinytra.adapter.edit.param;

import java.util.List;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import org.sinytra.adapter.api.PatchResult;
import org.sinytra.adapter.pipeline.ctx.MixinContext;
import org.sinytra.adapter.util.AdapterUtil;

public record RemoveParameterTransformer(int index, boolean invalidateUsage) implements ParameterTransformer {
    public RemoveParameterTransformer(int index) {
        this(index, true);
    }

    @Override
    public RemoveParameterTransformer offset(int offset) {
        return new RemoveParameterTransformer(this.index + offset, this.invalidateUsage);
    }

    @Override
    public PatchResult apply(ClassNode classNode, MethodNode methodNode, MixinContext context, List<Type> parameters,
            int offset) {
        final int target = this.index() + offset;
        if (target >= parameters.size()) {
            return PatchResult.PASS;
        }
        int slot = ParamTransformationUtil.getLVTIndex(parameters, !context.isStatic(), target);
        int width = parameters.get(target).getSize();
        int end = slot + width;

        methodNode.localVariables.removeIf(local -> local.index >= slot && local.index < end);
        methodNode.localVariables.forEach(local -> {
            if (local.index >= end) {
                local.index -= width;
            }
        });
        // The descriptor determines the slot layout even if the handler has no debug entries.
        AdapterUtil.replaceLVT(methodNode, index -> {
            if (index >= end)
                return index - width;
            return this.invalidateUsage && index >= slot ? -1 : index;
        });

        ParamTransformationUtil.updateParameterAnnotationArrays(methodNode, parameters.size(),
                annotations -> annotations.remove(target));
        parameters.remove(target);

        return PatchResult.COMPUTE_FRAMES;
    }
}
