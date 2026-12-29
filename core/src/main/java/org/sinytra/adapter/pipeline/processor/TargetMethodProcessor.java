package org.sinytra.adapter.pipeline.processor;

import java.util.List;
import java.util.Objects;

import org.sinytra.adapter.analysis.locals.LocalVariable;
import org.sinytra.adapter.analysis.locals.LocalsAnalyzer;
import org.sinytra.adapter.api.PatchResult;
import org.sinytra.adapter.model.config.Configuration;
import org.sinytra.adapter.pipeline.Recipe;
import org.sinytra.adapter.pipeline.TxResult;
import org.sinytra.adapter.pipeline.ctx.MixinContext;

public class TargetMethodProcessor implements Processor {
    @Override
    public TxResult process(MixinContext context, Configuration dirty, Recipe recipe) {
        if (dirty.getTargetMethod() == null)
            return TxResult.FAIL;

        if (Objects.equals(recipe.clean().getTargetClass(), dirty.getTargetClass())
                && trimUnusedCapturedLocals(context, recipe) == PatchResult.COMPUTE_FRAMES) {
            return TxResult.COMPUTE_FRAMES;
        }

        return TxResult.SUCCESS;
    }

    private static PatchResult trimUnusedCapturedLocals(MixinContext context, Recipe recipe) {
        LocalsAnalyzer.CapturedLocals capturedLocals = context.locals().resolveCapturedLocals(recipe.getDirtyTarget());
        if (capturedLocals == null)
            return PatchResult.PASS;

        List<LocalVariable> availableLocals = context.locals().resolveAvailableLocals(capturedLocals.target());
        // Only handle cases with no locals beyond the target parameters, such as a retarget to a lambda.
        if (availableLocals == null || !availableLocals.isEmpty())
            return PatchResult.PASS;

        return LocalsAnalyzer.analyzeCapturedLocals(capturedLocals, context.methodNode()).remover().apply(context);
    }
}
