package org.sinytra.adapter.analysis.locals;

import static org.sinytra.adapter.model.param.MethodParameters.ParamGroup.CAPTURED_PARAMS;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.mojang.logging.LogUtils;
import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;

import org.sinytra.adapter.analysis.InsnTraversal;
import org.sinytra.adapter.analysis.compare.InstructionMatcher;
import org.sinytra.adapter.analysis.method.MethodAnalyzer;
import org.sinytra.adapter.analysis.params.LayeredParamsDiffSnapshot;
import org.sinytra.adapter.analysis.params.ParamDiffResolver;
import org.sinytra.adapter.analysis.params.ParamsEditDistance;
import org.sinytra.adapter.edit.param.TransformParameters;
import org.sinytra.adapter.model.TargetPair;
import org.sinytra.adapter.model.config.Configuration;
import org.sinytra.adapter.model.param.MethodParameters;
import org.sinytra.adapter.model.param.Parameter;
import org.sinytra.adapter.model.param.Parameters;
import org.sinytra.adapter.pipeline.ctx.MixinContext;
import org.sinytra.adapter.util.AdapterUtil;
import org.sinytra.adapter.util.MixinBridge;
import org.sinytra.adapter.util.MixinBridge.LocalCandidate;
import org.sinytra.adapter.util.OpcodeUtil;

public final class LocalsAnalyzer {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final MixinContext context;

    public LocalsAnalyzer(MixinContext context) {
        this.context = context;
    }

    public record CapturedLocals(TargetPair target, int paramLocalStart, int paramLocalEnd, List<Type> expected) {
    }

    private record CapturedParameters(
            /// The index of the first captured parameter
            int start,
            List<Type> types) {
    }

    @Nullable
    private static CapturedParameters findCapturedParameters(MethodNode methodNode) {
        List<Parameter> params = Parameters.parse(methodNode);
        for (int i = 0; i < params.size() - 1; i++) {
            if (MethodParameters.ParamGroup.CI_CIR.predicate().test(params.get(i))) {
                List<Type> types = params.subList(i + 1, params.size()).stream()
                        .takeWhile(p -> !p.isLocalOrShare())
                        .map(Parameter::type)
                        .toList();
                return new CapturedParameters(i + 1, types);
            }
        }
        return null;
    }

    public boolean capturesLocals() {
        CapturedParameters captured = findCapturedParameters(this.context.methodNode());
        return captured != null && !captured.types().isEmpty();
    }

    @Nullable
    public CapturedLocals resolveCapturedLocals(@Nullable TargetPair dirtyTarget) {
        if (dirtyTarget == null) {
            return null;
        }
        MethodNode methodNode = this.context.methodNode();
        CapturedParameters captured = findCapturedParameters(methodNode);
        if (captured == null) {
            LOGGER.debug("Missing CI or CIR argument in injector of type {}",
                    this.context.methodAnnotation().getDesc());
            return null;
        }
        if (captured.types().isEmpty()) {
            return null;
        }
        int end = captured.start() + captured.types().size() - 1;
        return new CapturedLocals(dirtyTarget, captured.start(), end, captured.types());
    }

    public record CapturedLocalsInfo(CapturedLocals capturedLocals, LayeredParamsDiffSnapshot diff) {
    }

    @Nullable
    public CapturedLocalsInfo resolveCapturedLocalsInfo(TargetPair dirtyTarget) {
        CapturedLocals capturedLocals = resolveCapturedLocals(dirtyTarget);
        if (capturedLocals == null)
            return null;

        // Get available local variables at the injection point in the target method
        List<LocalVariable> available = resolveAvailableLocals(capturedLocals.target());
        if (available == null)
            return null;

        List<Type> availableTypes = available.stream().map(LocalVariable::type).toList();
        // Compare expected and available params
        LayeredParamsDiffSnapshot diff = ParamsEditDistance.diffTypes(capturedLocals.expected(), availableTypes,
                this.context.typeRelation());

        return new CapturedLocalsInfo(capturedLocals, diff);
    }

    public static List<VarInsnNode> findStoreInsns(MethodNode methodNode, int index) {
        List<VarInsnNode> stores = new ArrayList<>();
        for (AbstractInsnNode insn : methodNode.instructions) {
            if (insn instanceof VarInsnNode varInsn && varInsn.var == index
                    && OpcodeUtil.isStoreOpcode(varInsn.getOpcode())) {
                stores.add(varInsn);
            }
        }
        return stores;
    }

    public static InsnList findInitializerInsns(MethodNode methodNode, int index) {
        return collectInitializerInsns(methodNode, index, load -> {
        });
    }

    public static Optional<LocalVariableNode> findLocalWithInitializer(MethodNode method, String desc,
            InsnList initializer) {
        if (method.localVariables == null) {
            return Optional.empty();
        }
        return AdapterUtil.findOne(method.localVariables, lvn -> desc.equals(lvn.desc)
                && InstructionMatcher.test(initializer, findInitializerInsns(method, lvn.index)));
    }

    private static InsnList collectInitializerInsns(MethodNode methodNode, int index, Consumer<VarInsnNode> onLoad) {
        InsnList insns = new InsnList();
        List<VarInsnNode> stores = findStoreInsns(methodNode, index);
        if (!stores.isEmpty()) {
            for (AbstractInsnNode prev : InsnTraversal.untilLabel(stores.getFirst(), InsnTraversal.BACKWARD)) {
                if (prev instanceof VarInsnNode load && OpcodeUtil.isLoadOpcode(load.getOpcode())) {
                    onLoad.accept(load);
                }
                insns.insert(prev.clone(Map.of()));
            }
        }
        return insns;
    }

    public record CapturedLocalsTransform(Collection<Integer> used, TransformParameters remover) {
    }

    public List<LocalCandidate> findSelectableLocals(TargetPair target, AbstractInsnNode insn, Type type) {
        return MixinBridge
                .session(this.context.classNode().name, this.context.methodNode(), target.classNode(),
                        target.methodNode(), this.context.environment())
                .findLocalCandidates(type, insn, false);
    }

    public int resolveSelectedLocal(TargetPair target, AbstractInsnNode insn, Type type) {
        return MixinBridge
                .session(this.context.classNode().name, this.context.methodNode(), target.classNode(),
                        target.methodNode(), this.context.environment())
                .findLocal(this.context.methodAnnotation().unwrap(), type, insn);
    }

    public int resolveLocalOrdinal(TargetPair target, AbstractInsnNode insn, Type type, int index) {
        return findSelectableLocals(target, insn, type).stream()
                .filter(c -> c.index() == index)
                .mapToInt(LocalCandidate::ordinal)
                .findFirst()
                .orElse(-1);
    }

    public int resolveLocalIndex(TargetPair target, AbstractInsnNode insn, Type type, int ordinal) {
        return findSelectableLocals(target, insn, type).stream()
                .filter(c -> c.ordinal() == ordinal)
                .mapToInt(LocalCandidate::index)
                .findFirst()
                .orElse(-1);
    }

    @Nullable
    public List<LocalVariable> resolveAvailableLocals(TargetPair target) {
        Type[] targetParams = Type.getArgumentTypes(target.methodNode().desc);
        int lvtOffset = MethodAnalyzer.isStatic(target.methodNode()) ? 0 : 1;
        int targetLocalPos = targetParams.length + lvtOffset;

        List<AbstractInsnNode> targetInsns = this.context.injections().find(target);
        if (targetInsns.isEmpty()) {
            LOGGER.debug("Skipping LVT patch, no target instructions found");
            return null;
        }

        LocalVariableNode[] localVariables = MixinBridge.getLocalsAt(target.classNode(), target.methodNode(),
                targetInsns.getFirst(), this.context.environment().fabricLVTCompatibility());
        LocalVariable[] locals = Stream.of(localVariables)
                .filter(Objects::nonNull)
                .map(lv -> new LocalVariable(lv.index, Type.getType(lv.desc)))
                .toArray(LocalVariable[]::new);
        return AdapterUtil.summariseLocals(locals, targetLocalPos);
    }

    public List<Type> findDirtyCapturedParams(Configuration clean, Configuration dirty) {
        List<Type> cleanCaptured = clean.getParameters().getTypes(CAPTURED_PARAMS);
        List<Type> dirtyCaptured = new ArrayList<>();

        if (!cleanCaptured.isEmpty()) {
            TargetPair cleanPair = this.context.cleanMethods().resolve(clean.getTargetMethod());
            TargetPair dirtyPair = this.context.dirtyMethods().resolve(dirty.getTargetMethod());
            if (cleanPair == null || dirtyPair == null)
                return dirtyCaptured;
            MethodNode cleanTarget = cleanPair.methodNode();
            MethodNode dirtyTarget = dirtyPair.methodNode();

            LayeredParamsDiffSnapshot diff = ParamsEditDistance.diffParameters(cleanTarget, dirtyTarget,
                    this.context.typeRelation());

            List<Type> cleanTargetParams = Parameters.getParameterTypes(cleanTarget.desc);
            if (cleanCaptured.size() > cleanTargetParams.size())
                return dirtyCaptured;

            List<Type> capturedSublist = cleanTargetParams.subList(0, cleanCaptured.size());
            if (!cleanCaptured.equals(capturedSublist))
                return dirtyCaptured;

            ParamDiffResolver.ParamEvalResult evalResult = ParamDiffResolver.resolve(cleanTargetParams, diff);

            int maxIndex = capturedSublist.stream()
                    .map(evalResult::getUpdated)
                    .filter(Objects::nonNull)
                    .mapToInt(ParamDiffResolver.ParamState::dirtyIndex)
                    .max()
                    .orElse(-1);

            if (maxIndex != -1) {
                List<Type> dirtyTargetParams = Parameters.getParameterTypes(dirtyTarget.desc);
                dirtyCaptured = List.copyOf(dirtyTargetParams.subList(0, maxIndex + 1));
            }
        }

        return dirtyCaptured;
    }

    public static CapturedLocalsTransform analyzeCapturedLocals(CapturedLocals capturedLocals, MethodNode methodNode) {
        // Use physical slots, not debug scopes. A slot reused later is still unsafe to remove.
        BitSet accessed = new BitSet();
        for (AbstractInsnNode insn : methodNode.instructions) {
            if (insn instanceof VarInsnNode varInsn) {
                accessed.set(varInsn.var);
                switch (varInsn.getOpcode()) {
                    case Opcodes.LLOAD, Opcodes.DLOAD, Opcodes.LSTORE, Opcodes.DSTORE -> accessed.set(varInsn.var + 1);
                }
            } else if (insn instanceof IincInsnNode increment) {
                accessed.set(increment.var);
            }
        }

        Type[] parameters = Type.getArgumentTypes(methodNode.desc);
        int slot = MethodAnalyzer.isStatic(methodNode) ? 0 : 1;
        for (Type parameter : parameters) {
            slot += parameter.getSize();
        }

        List<Integer> used = new ArrayList<>();
        TransformParameters.Builder remover = TransformParameters.builder();
        // Remove from the end first so the remaining parameter indices stay stable.
        for (int i = parameters.length - 1; i >= capturedLocals.paramLocalStart(); i--) {
            int width = parameters[i].getSize();
            slot -= width;
            if (i > capturedLocals.paramLocalEnd())
                continue;

            if (accessed.get(slot) || (width == 2 && accessed.get(slot + 1))) {
                used.add(i);
            } else {
                remover.remove(i);
            }
        }
        return new CapturedLocalsTransform(used, remover.build());
    }
}
