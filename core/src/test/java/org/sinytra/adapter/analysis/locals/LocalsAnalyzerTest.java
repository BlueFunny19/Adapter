package org.sinytra.adapter.analysis.locals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import org.sinytra.adapter.api.ClassLookup;
import org.sinytra.adapter.api.PatchEnvironment;
import org.sinytra.adapter.api.PatchResult;
import org.sinytra.adapter.model.TargetPair;
import org.sinytra.adapter.model.ann.AnnotationHandle;
import org.sinytra.adapter.model.ann.ClassTarget;
import org.sinytra.adapter.model.config.MutableConfiguration;
import org.sinytra.adapter.model.constant.MixinAnnotations;
import org.sinytra.adapter.pipeline.ctx.MixinContext;
import org.sinytra.adapter.pipeline.ctx.PatchContextImpl;
import org.sinytra.adapter.pipeline.injector.InjectMixin;

class LocalsAnalyzerTest {
    @Test
    void keepsAccessedSlotsAndRemovesAnUnusedWideCaptureWithoutDebugInfo() throws Throwable {
        var owner = new ClassNode();
        try (var bytes = StrippedHandler.class.getResourceAsStream("/" + Type.getInternalName(StrippedHandler.class)
                + ".class")) {
            new ClassReader(bytes).accept(owner, ClassReader.SKIP_DEBUG);
        }
        var handler = owner.methods.stream().filter(method -> method.name.equals("capture")).findFirst().orElseThrow();
        var target = owner.methods.stream().filter(method -> method.name.equals("target")).findFirst().orElseThrow();
        AnnotationNode mixin = owner.invisibleAnnotations.stream()
                .filter(annotation -> annotation.desc.equals(MixinAnnotations.MIXIN)).findFirst().orElseThrow();
        ClassTarget classTarget = ClassTarget.parse(new AnnotationHandle(mixin), reference -> reference);
        ClassLookup classes = name -> name.equals(owner.name) ? Optional.of(owner) : Optional.empty();
        PatchEnvironment environment = PatchEnvironment.create(null, classes, classes, null, 0);
        var patch = new PatchContextImpl(owner, classTarget, classTarget.getTypes(), environment);
        var inject = new InjectMixin();
        AnnotationHandle annotation = new AnnotationHandle(handler.visibleAnnotations.getFirst());
        var context = new MixinContext(inject, patch, classTarget, owner, handler, annotation,
                annotation.getNested("at").orElseThrow(), inject.getFlags(),
                MutableConfiguration.create(inject.getConfigurationTemplate()));

        var captured = context.locals().resolveCapturedLocals(new TargetPair(owner, target));
        assertNotNull(captured);
        var transform = LocalsAnalyzer.analyzeCapturedLocals(captured, handler);
        PatchResult result = context.audited(transform, () -> transform.remover().apply(context));

        var writer = new ClassWriter(result == PatchResult.COMPUTE_FRAMES
                ? ClassWriter.COMPUTE_FRAMES
                : ClassWriter.COMPUTE_MAXS);
        owner.accept(writer);
        var lookup = MethodHandles.lookup().defineHiddenClass(writer.toByteArray(), true);
        Class<?> transformed = lookup.lookupClass();
        Object receiver = lookup.findConstructor(transformed, MethodType.methodType(void.class)).invoke();
        var capture = lookup.findVirtual(transformed, "capture", MethodType.methodType(void.class,
                long.class, CallbackInfoReturnable.class, long.class, String.class, int.class));
        var callback = new CallbackInfoReturnable<Long>("capture", true);
        capture.invoke(receiver, 10L, callback, 7L, "", 1);
        assertEquals(Long.valueOf(-17L), callback.getReturnValue());
    }

    @Mixin(StrippedHandler.class)
    private static final class StrippedHandler {
        private long target(long context) {
            long captured = context + 1;
            double unused = 2.0;
            String label = Long.toString(context);
            int counter = label.length();
            return captured + (long) unused + counter;
        }

        @Inject(method = "target", at = @At("RETURN"), locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true)
        private void capture(long context, CallbackInfoReturnable<Long> callback, long captured, double unused,
                String label, int counter) {
            long adjusted = context + captured;
            if (label.isEmpty()) {
                adjusted = -adjusted;
            }
            counter++;
            callback.setReturnValue(adjusted);
        }
    }
}
