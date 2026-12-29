package org.sinytra.adapter.patch.test.mc_26_3.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.List;
import java.util.stream.StreamSupport;
import java.util.zip.ZipFile;

import com.mojang.logging.LogUtils;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.FabricUtil;

import org.sinytra.adapter.api.ClassLookup;
import org.sinytra.adapter.api.DynamicPatches;
import org.sinytra.adapter.api.PatchEnvironment;
import org.sinytra.adapter.api.Patcher;
import org.sinytra.adapter.api.RefmapHolder;
import org.sinytra.adapter.api.ZipClassLookup;
import org.sinytra.adapter.model.ann.AnnotationHandle;
import org.sinytra.adapter.model.constant.MixinAnnotations;
import org.sinytra.adapter.patch.test_main.mixin.MinecraftMixinPatchTest;
import org.sinytra.adapter.util.AdapterUtil;

public class DynamicMixinPatchTest extends MinecraftMixinPatchTest {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final String FIXTURES = "org/sinytra/adapter/test/mc_26_3/mixin/";
    private static final String BLOCK_EXTENSION = "net/neoforged/neoforge/common/extensions/IBlockExtension";
    private static ZipFile cleanJar;

    private Patcher patcher;
    private PatchEnvironment patchEnvironment;

    @BeforeAll
    static void openGameJar() throws IOException {
        cleanJar = openCleanJar();
    }

    @AfterAll
    static void closeGameJar() throws IOException {
        if (cleanJar != null) {
            cleanJar.close();
        }
    }

    @BeforeEach
    void initialize() {
        ClassLookup cleanLookup = new ZipClassLookup(cleanJar);
        ClassLookup dirtyLookup = createDirtyLookup();
        patchEnvironment = PatchEnvironment.create(
                new RefmapHolder() {
                    @Override
                    public String remap(String cls, String reference) {
                        return reference;
                    }

                    @Override
                    public void copyEntries(String from, String to) {
                    }
                },
                cleanLookup,
                dirtyLookup,
                new BytecodeFixerUpperTestFrontend(cleanLookup, dirtyLookup).unwrap(),
                FabricUtil.COMPATIBILITY_LATEST);
        patcher = Patcher.builder(patchEnvironment)
                .classTransformers(DynamicPatches.CLASS_PATCHES)
                .methodTransformers(DynamicPatches.methodTransformers(List.of()))
                .build();
    }

    @AfterEach
    void postTest() {
        if (patchEnvironment != null) {
            LOGGER.info("Complete report:\n\n{}", patchEnvironment.auditTrail().getCompleteReport());
        }
    }

    @Test
    void testModifyConstantMovedIntoExtension() throws Exception {
        assertSameCodeExtracted(
                FIXTURES + "LivingEntityMixin",
                "sinkSpeed",
                "net/neoforged/neoforge/common/extensions/ILivingEntityExtension",
                assertTargetMethod());
    }

    @Test
    void testWrapOperationMovedIntoExtension() throws Exception {
        assertSameCodeExtracted(
                FIXTURES + "PowderSnowBlockMixin",
                "walkOnSnow",
                "net/neoforged/neoforge/common/extensions/IItemExtension",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testAnonymousTargetUnchanged() throws Exception {
        assertMixinTarget(FIXTURES + "DispenseItemBehaviorMixin", "dispense",
                "net/minecraft/core/dispenser/DispenseItemBehavior$10");
    }

    @Test
    void testAnonymousTargetRenumbered() throws Exception {
        assertMixinTarget(FIXTURES + "FunctionCommandExecutorMixin", "readArguments",
                "net/minecraft/server/commands/FunctionCommand$2");
    }

    @Test
    void testFieldTypeAdaptedOnce() throws Exception {
        ClassNode patched = load(FIXTURES + "RangedCrossbowAttackGoalMixin", List.of("readMob")).patched();
        String once = describeMethod(patched, "readMob");
        patcher.process(patched);
        assertEquals(once, describeMethod(patched, "readMob"));
        assertEquals(1, once.split("CHECKCAST net/minecraft/world/entity/monster/Monster", -1).length - 1, once);
    }

    @Test
    void testFieldTypeChangedAccessor() throws Exception {
        ClassNode patched = load(FIXTURES + "RangedCrossbowAttackGoalAccessor", List.of("getMob")).patched();
        MethodNode accessor = patched.methods.stream().filter(m -> m.name.equals("getMob")).findFirst().orElseThrow();
        assertNull(AdapterUtil.getAnnotation(accessor.visibleAnnotations, MixinAnnotations.ACCESSOR));
        AnnotationNode invoker = AdapterUtil.getAnnotation(accessor.visibleAnnotations, MixinAnnotations.INVOKER);
        assertNotNull(invoker);
        assertEquals("adapter$mob()Lnet/minecraft/world/entity/monster/Monster;",
                AdapterUtil.getAnnotationValue(invoker, "value"));
    }

    private static String describeMethod(ClassNode classNode, String name) {
        MethodNode method = classNode.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
        Textifier textifier = new Textifier();
        method.accept(new TraceMethodVisitor(textifier));
        return String.join("", textifier.getText().stream().map(String::valueOf).toList());
    }

    @Test
    void testExtractUsingCodePath() throws Exception {
        assertSameCodeExtracted(
                FIXTURES + "LivingEntityMixin",
                "playSoundCorrectlyForBlocks",
                BLOCK_EXTENSION,
                assertTargetMethod());
    }

    @Test
    void testRelocationsToTheSameTargetKeepTheirSourceHandlersSeparate() throws Exception {
        String livingEntityMixin = FIXTURES + "LivingEntityMixin";
        String entityMixin = FIXTURES + "EntityMixin";
        load(livingEntityMixin, List.of("playSoundCorrectlyForBlocks"));
        load(entityMixin, List.of("adjustStepSoundVolume"));

        ClassNode livingEntityTarget = generatedMixin(patchEnvironment, livingEntityMixin, BLOCK_EXTENSION);
        ClassNode entityTarget = generatedMixin(patchEnvironment, entityMixin, BLOCK_EXTENSION);
        Assertions.assertThat(livingEntityTarget.methods).extracting(m -> m.name)
                .contains("playSoundCorrectlyForBlocks")
                .noneMatch(name -> name.startsWith("adjustStepSoundVolume$adapter$mirror"));
        Assertions.assertThat(entityTarget.methods).extracting(m -> m.name)
                .anyMatch(name -> name.startsWith("adjustStepSoundVolume$adapter$mirror"))
                .doesNotContain("playSoundCorrectlyForBlocks");
    }

    @Test
    void testModifyArgChangedTargetDesc() throws Exception {
        assertSameCode(
                FIXTURES + "LevelExtractorMixin",
                "adjustExtractionPartialTick",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testShiftedVariableToExpression() throws Exception {
        assertSameCode(
                FIXTURES + "MinecraftMixin",
                "modifyAttackedPos",
                assertType(),
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testTargetInheritedDelegatingDefault() throws Exception {
        assertSameCode(
                FIXTURES + "MultiPartModelMixin",
                "onSetSeed",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testModifyVariableCapturedTargetArgs() throws Exception {
        assertSameCode(
                FIXTURES + "MultiPartModelMixin",
                "modifyRandom",
                assertTargetMethod());
    }

    @Test
    void testAppliedOrdinalShift() throws Exception {
        assertSameCode(
                FIXTURES + "CameraMixin",
                "addRoll1",
                assertTargetMethod(),
                assertInjectionPoint(),
                assertAudit("ordinal 1 now selects another instruction"));
    }

    @Test
    void testShiftedOrdinal() throws Exception {
        assertSameCode(
                FIXTURES + "CameraMixin",
                "addRoll3",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testWrapWithConditionReplacedCall() throws Exception {
        assertSameCode(
                FIXTURES + "CameraMixin",
                "addRoll2",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testMovedAndChangedCall() throws Exception {
        assertSameCode(
                FIXTURES + "MultiPartModelMixin",
                "beforeCollectChildParts",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testSplitPieceOfRemovedTarget() throws Exception {
        assertSameCode(
                FIXTURES + "HudMixin",
                "skipContextualBar",
                assertTargetMethod(),
                assertInjectionPoint());
        assertSameCode(
                FIXTURES + "HudMixin",
                "skipContextualBarBackground",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testMirrorIntoInstanceCallee() throws Exception {
        assertMirroredStepSound("adjustStepSoundVolume");
    }

    @Test
    void testMirrorFromChangedTarget() throws Exception {
        assertMirroredStepSound("adjustMuffledStepSoundVolume");
    }

    @Test
    void testHandlerUsingThisNotMoved() throws Exception {
        assertMirroredStepSound("adjustStepSoundVolumeOfThis");
    }

    @Test
    void testWrapOperationMirrorGuarded() throws Exception {
        String source = FIXTURES + "EntityMixin";
        assertSameCode(
                source,
                "wrapStepSound",
                assertUnique(),
                assertHasGeneratedMethod(source, BLOCK_EXTENSION),
                (patched, expected, env) -> {
                    ClassNode generated = generatedMixin(env, source, BLOCK_EXTENSION);
                    MethodNode mirror = generated.methods.stream()
                            .filter(m -> m.name.startsWith("wrapStepSound$adapter$mirror")).findFirst().orElseThrow();
                    assertVerifies(generated, mirror);
                    Assertions.assertThat(AdapterUtil.methodNodeToString(mirror))
                            .as("Mirror calls the original operation when it doesn't run the handler")
                            .contains(
                                    "INVOKEVIRTUAL net/minecraft/world/entity/Entity.adapter$via$EntityMixin$wrapStepSound ()Z")
                            .contains(
                                    "INVOKEINTERFACE com/llamalad7/mixinextras/injector/wrapoperation/Operation.call ([Ljava/lang/Object;)Ljava/lang/Object;");
                });
    }

    private static void assertVerifies(ClassNode owner, MethodNode method) {
        try {
            new Analyzer<>(new BasicVerifier()).analyze(owner.name, method);
        } catch (AnalyzerException e) {
            throw new AssertionError(
                    "Invalid bytecode in " + method.name + "\n" + AdapterUtil.methodNodeToString(method), e);
        }
    }

    @Test
    void testMirrorGuardedByOriginCall() throws Exception {
        assertMirroredStepSound("adjustCombinationStepSoundVolume");
        ClassNode guards = generatedMixin(patchEnvironment, FIXTURES + "EntityMixin",
                "net/minecraft/world/entity/Entity");
        MethodNode wrapper = guards.methods.stream()
                .filter(m -> m.name.equals("adapter$via$EntityMixin$adjustCombinationStepSoundVolume$wrap"))
                .findFirst().orElseThrow();
        assertVerifies(guards, wrapper);
        Assertions.assertThat(wrapper.tryCatchBlocks).singleElement().satisfies(block -> assertNull(block.type));
        AnnotationNode annotation = wrapper.visibleAnnotations.getFirst();
        assertEquals(MixinAnnotations.WRAP_OPERATION, annotation.desc);
        AnnotationHandle guard = new AnnotationHandle(annotation);
        Assertions.assertThat(guard.<List<String>>getValue("method").orElseThrow().get())
                .containsExactly(
                        "playCombinationStepSounds(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)V");
        Assertions.assertThat(AdapterUtil.methodNodeToString(wrapper))
                .contains("target=\"Lnet/minecraft/world/level/block/state/BlockState;playStepSound(")
                .contains("INVOKEINTERFACE com/llamalad7/mixinextras/injector/wrapoperation/Operation.call");
    }

    private void assertMirroredStepSound(String handler) throws Exception {
        String source = FIXTURES + "EntityMixin";
        assertSameCode(
                source,
                handler,
                assertUnique(),
                assertHasGeneratedMethod(source, BLOCK_EXTENSION),
                (patched, expected, env) -> {
                    ClassNode generated = generatedMixin(env, source, BLOCK_EXTENSION);
                    MethodNode mirror = generated.methods.stream()
                            .filter(m -> m.name.startsWith(handler + "$adapter$mirror")).findFirst().orElseThrow();
                    assertVerifies(generated, mirror);
                    Assertions.assertThat(mirror.desc).isEqualTo("(FLnet/minecraft/world/entity/Entity;)F");
                    AnnotationHandle modifyArg = new AnnotationHandle(mirror.visibleAnnotations.getFirst());
                    Assertions.assertThat(modifyArg.<List<String>>getValue("method").orElseThrow().get())
                            .containsExactly(
                                    "playStepSound(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/Entity;FF)V");
                    AnnotationNode local = mirror.invisibleParameterAnnotations[1].getFirst();
                    Assertions.assertThat(local.values).containsExactly("argsOnly", true, "index", 4);
                    MethodInsnNode active = (MethodInsnNode) StreamSupport
                            .stream(mirror.instructions.spliterator(), false)
                            .filter(MethodInsnNode.class::isInstance)
                            .findFirst()
                            .orElseThrow();
                    Assertions.assertThat(active.owner + "." + active.name + active.desc)
                            .as("Mirror runs only for calls from the original method")
                            .isEqualTo("net/minecraft/world/entity/Entity.adapter$via$EntityMixin$" + handler + "()Z");
                });
    }

    @Test
    void testModifyExpressionValueReplacedHook() throws Exception {
        assertSameCode(
                FIXTURES + "LivingEntityItemMixin",
                "cancelItemUsing",
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Test
    void testModifyArgsMovedIntoHook() throws Exception {
        LoadResult result = load(FIXTURES + "FogRendererMixin", List.of("darkenFogColor"));
        ClassNode generated = generatedMixin(result.env(), FIXTURES + "FogRendererMixin",
                "net/neoforged/neoforge/client/ClientHooks");
        MethodNode moved = generated.methods.stream().filter(m -> m.name.equals("darkenFogColor")).findFirst()
                .orElseThrow();
        Assertions.assertThat(moved.access & Opcodes.ACC_STATIC).as("Static handler").isNotZero();
        Assertions.assertThat(moved.access & Opcodes.ACC_PRIVATE).as("Private static handler").isNotZero();
        AnnotationHandle modifyArgs = new AnnotationHandle(moved.visibleAnnotations.getFirst());
        Assertions.assertThat(modifyArgs.<List<String>>getValue("method").orElseThrow().get())
                .containsExactly(
                        "getFogColor(Lnet/minecraft/client/Camera;FLnet/minecraft/client/multiplayer/ClientLevel;IFFFFLorg/joml/Vector4f;)V");
    }

    @Test
    void testModifyConstantReplacedByField() throws Exception {
        assertSameCode(
                FIXTURES + "HudMixin",
                "raiseVehicleHearts",
                assertType(),
                assertTargetMethod(),
                assertInjectionPoint());
    }

    @Override
    protected LoadResult load(String className, List<String> allowedMethods) throws Exception {
        ClassNode patched = loadClass(className);
        for (String method : allowedMethods) {
            Assertions.assertThat(patched.methods).as("Input handlers for %s", className)
                    .anyMatch(m -> m.name.equals(method));
        }
        patched.methods.removeIf(m -> !allowedMethods.contains(m.name)
                && allowedMethods.stream().noneMatch(name -> m.name.startsWith("lambda$" + name + "$")));
        patcher.process(patched);
        return new LoadResult(patchEnvironment, patched, loadClass(className));
    }
}
