package org.sinytra.adapter.pipeline.locate;

import java.util.List;

import org.objectweb.asm.tree.AbstractInsnNode;

import org.sinytra.adapter.pipeline.Recipe;
import org.sinytra.adapter.pipeline.ctx.MixinContext;

public interface Locator {
    List<Candidate> locate(MixinContext context, Recipe recipe, Scope scope, AbstractInsnNode cleanInsn);
}
