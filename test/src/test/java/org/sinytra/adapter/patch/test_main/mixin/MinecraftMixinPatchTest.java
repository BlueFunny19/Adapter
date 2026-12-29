package org.sinytra.adapter.patch.test_main.mixin;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import java.util.zip.ZipFile;

import com.mojang.logging.LogUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.assertj.core.api.Assertions;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import org.slf4j.Logger;

import org.sinytra.adapter.analysis.compare.InsnComparator;
import org.sinytra.adapter.api.ClassLookup;
import org.sinytra.adapter.api.MixinClassGenerator;
import org.sinytra.adapter.api.PatchEnvironment;
import org.sinytra.adapter.model.ann.AnnotationHandle;
import org.sinytra.adapter.model.ann.AnnotationValueHandle;
import org.sinytra.adapter.model.ann.AtData;
import org.sinytra.adapter.model.ann.ExpressionData;
import org.sinytra.adapter.model.constant.MixinAnnotations;
import org.sinytra.adapter.util.AdapterUtil;

public abstract class MinecraftMixinPatchTest {
    private static final Logger LOGGER = LogUtils.getLogger();

    public interface AssertCallback {
        void accept(MethodNode patched, MethodNode expected, PatchEnvironment env);
    }

    protected abstract LoadResult load(String className, List<String> allowedMethods) throws Exception;

    protected final void assertSameCode(
            String className,
            String testName,
            AssertCallback... assertions) throws Exception {
        assertSameCodeExtracted(className, testName, null, assertions);
    }

    protected final void assertSameCodeExtracted(
            String className,
            String testName,
            String destinationClass,
            AssertCallback... assertions) throws Exception {
        final LoadResult result = load(className, List.of(testName));

        final ClassNode outputClass = destinationClass != null
                ? generatedMixin(result.env(), className, destinationClass)
                : result.patched;

        final MethodNode patched = outputClass.methods
                .stream().filter(m -> m.name.equals(testName))
                .findFirst().orElse(null);
        final MethodNode expected = result.expected.methods
                .stream().filter(m -> m.name.equals(testName + "Expected"))
                .findFirst().orElse(null);
        assertNotNull(patched, () -> "Missing patched handler " + outputClass.name + "." + testName);
        assertNotNull(expected, () -> "Missing expected handler " + className + "." + testName + "Expected");
        assertEquals(expected.desc, patched.desc, "Handler descriptor");

        LOGGER.info("Patched node: \n{}", AdapterUtil.methodNodeToString(patched));

        normalizeExpectedLambdas(result.expected, testName, expected);
        assertInstructions(patched, expected);

        Assertions.assertThat(patched.localVariables)
                .as("LVT")
                .usingElementComparator(Comparator.<LocalVariableNode>comparingInt(n -> n.index)
                        .thenComparing(n -> n.name)
                        .thenComparing((a, b) -> {
                            if (destinationClass != null && a.desc.contains(outputClass.name)
                                    && b.desc.contains(className)) {
                                return 0;
                            }
                            return a.desc.compareTo(b.desc);
                        }))
                .withRepresentation(object -> {
                    if (object instanceof LocalVariableNode[] lvn) {
                        object = List.of(lvn);
                    }
                    return ((List<LocalVariableNode>) object).stream()
                            .map(n -> n.index + ": " + n.name + " (" + n.desc + ")")
                            .collect(Collectors.joining("\n"));
                })
                .containsExactlyInAnyOrder(expected.localVariables.toArray(LocalVariableNode[]::new));

        Assertions.assertThat(Objects.requireNonNullElseGet(patched.invisibleParameterAnnotations, () -> new List[0]))
                .as("Invisible parameter annotations")
                .usingElementComparator(Comparator.comparing(l -> l == null
                        ? "null"
                        : ((List<AnnotationNode>) l).stream().map(a -> a.desc).toList().toString()))
                .withRepresentation(object -> {
                    if (object instanceof List<?> list) {
                        object = list.toArray(List[]::new);
                    }
                    return Stream.of(((List<AnnotationNode>[]) object))
                            .<String>map(n -> n == null ? "null" : n.stream().map(o -> o.desc).toList().toString())
                            .collect(Collectors.joining("\n  "));
                })
                .containsExactlyInAnyOrder(
                        Objects.requireNonNullElseGet(expected.invisibleParameterAnnotations, () -> new List[0]));

        Stream.of(assertions).forEach(c -> c.accept(patched, expected, result.env()));
    }

    protected final void assertPatched(String className, String testName, AssertCallback... assertions)
            throws Exception {
        LoadResult result = load(className, List.of(testName));
        MethodNode patched = result.patched.methods.stream()
                .filter(m -> m.name.equals(testName))
                .findFirst()
                .orElseThrow();
        Stream.of(assertions).forEach(c -> c.accept(patched, null, result.env()));
    }

    protected final void assertSameField(
            String className,
            String testName) throws Exception {
        final LoadResult result = load(className, List.of(testName));
        final FieldNode patched = result.patched.fields
                .stream().filter(m -> m.name.equals(testName))
                .findFirst().orElseThrow();
        final FieldNode expected = result.expected.fields
                .stream().filter(m -> m.name.equals(testName + "Expected"))
                .findFirst().orElseThrow();

        LOGGER.info("Patched field node: {} {}", patched.name, patched.desc);

        assertEquals(expected.desc, patched.desc, "Field types differ");
    }

    protected final void assertMixinTarget(String className, String testName, String expectedTarget) throws Exception {
        ClassNode patched = load(className, List.of(testName)).patched();
        AnnotationNode mixin = patched.invisibleAnnotations.stream().filter(a -> a.desc.equals(MixinAnnotations.MIXIN))
                .findFirst().orElseThrow();
        Object targets = new AnnotationHandle(mixin).getValue("targets")
                .or(() -> new AnnotationHandle(mixin).getValue("value"))
                .orElseThrow().get();
        List<String> names = ((List<?>) targets).stream()
                .map(t -> t instanceof Type type ? type.getInternalName() : ((String) t).replace('.', '/'))
                .toList();
        assertEquals(List.of(expectedTarget), names, "Mixin targets");
    }

    // javac names the fixture's input and expected lambdas independently. Retain every
    // other part of the expected handle, and require the patch to keep the input name.
    private static void normalizeExpectedLambdas(ClassNode fixture, String testName, MethodNode expected) {
        List<InvokeDynamicInsnNode> expectedLambdas = lambdaCalls(expected);
        if (expectedLambdas.isEmpty()) {
            return;
        }
        MethodNode input = fixture.methods.stream().filter(m -> m.name.equals(testName)).findFirst().orElseThrow();
        List<InvokeDynamicInsnNode> inputLambdas = lambdaCalls(input);
        assertEquals(inputLambdas.size(), expectedLambdas.size(), "Fixture lambda count");
        for (int i = 0; i < expectedLambdas.size(); i++) {
            InvokeDynamicInsnNode call = expectedLambdas.get(i);
            Handle handle = (Handle) call.bsmArgs[1];
            Handle original = (Handle) inputLambdas.get(i).bsmArgs[1];
            call.bsmArgs[1] = new Handle(handle.getTag(), handle.getOwner(), original.getName(), handle.getDesc(),
                    handle.isInterface());
        }
    }

    private static List<InvokeDynamicInsnNode> lambdaCalls(MethodNode method) {
        String prefix = "lambda$" + method.name + "$";
        return StreamSupport.stream(method.instructions.spliterator(), false)
                .filter(InvokeDynamicInsnNode.class::isInstance)
                .map(InvokeDynamicInsnNode.class::cast)
                .filter(i -> i.bsmArgs.length > 1 && i.bsmArgs[1] instanceof Handle handle
                        && handle.getName().startsWith(prefix))
                .toList();
    }

    private record MethodCode(List<AbstractInsnNode> instructions, List<Integer> targets) {
        static MethodCode of(MethodNode method) {
            var instructions = new ArrayList<AbstractInsnNode>();
            var positions = new HashMap<LabelNode, Integer>();
            var targets = new ArrayList<LabelNode>();
            // Source line numbers and stack frames are independent of executable offsets.
            for (var insn : method.instructions) {
                if (insn instanceof LabelNode label) {
                    positions.put(label, instructions.size());
                } else if (insn.getOpcode() >= 0) {
                    instructions.add(insn);
                }
                if (insn instanceof JumpInsnNode jump) {
                    targets.add(jump.label);
                } else if (insn instanceof LookupSwitchInsnNode lookup) {
                    targets.add(lookup.dflt);
                    targets.addAll(lookup.labels);
                } else if (insn instanceof TableSwitchInsnNode table) {
                    targets.add(table.dflt);
                    targets.addAll(table.labels);
                }
            }
            for (var block : method.tryCatchBlocks) {
                targets.add(block.start);
                targets.add(block.end);
                targets.add(block.handler);
            }
            return new MethodCode(instructions,
                    targets.stream().map(label -> Objects.requireNonNull(positions.get(label))).toList());
        }
    }

    private static void assertInstructions(MethodNode patched, MethodNode expected) {
        MethodCode reference = MethodCode.of(expected);
        MethodCode actual = MethodCode.of(patched);
        assertEquals(reference.instructions().size(), actual.instructions().size(), "Instruction count");
        for (int i = 0; i < actual.instructions().size(); i++) {
            assertTrue(InsnComparator.insnEqual(reference.instructions().get(i), actual.instructions().get(i)),
                    "Instruction " + i);
        }
        assertEquals(reference.targets(), actual.targets(), "Branch and catch targets");
        assertEquals(expected.tryCatchBlocks.stream().map(block -> block.type).toList(),
                patched.tryCatchBlocks.stream().map(block -> block.type).toList(), "Catch types");
    }

    public record LoadResult(PatchEnvironment env, ClassNode patched, ClassNode expected) {
    }

    public static ClassNode loadClass(String name) throws IOException {
        return readClass(name).orElseThrow(() -> new IOException("Missing classpath resource " + name + ".class"));
    }

    private static Optional<ClassNode> readClass(String name) throws IOException {
        try (InputStream stream = MinecraftMixinPatchTest.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (stream == null) {
                return Optional.empty();
            }
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, 0);
            return Optional.of(node);
        }
    }

    protected static ZipFile openCleanJar() throws IOException {
        String path = System.getProperty("adapter.clean.path");
        assertNotNull(path, "Set adapter.clean.path to the vanillaDeobfuscated Minecraft artifact");
        return new ZipFile(Path.of(path).toFile());
    }

    protected static ClassLookup createDirtyLookup() {
        return name -> {
            try {
                return readClass(name);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not read patched class " + name, e);
            }
        };
    }

    protected AssertCallback assertUnique() {
        return (patched, expected, env) -> {
            Assertions
                    .assertThat(patched.visibleAnnotations.stream()
                            .anyMatch(ann -> ann.desc.equals(MixinAnnotations.UNIQUE)))
                    .as("Unique method")
                    .isEqualTo(expected.visibleAnnotations.stream()
                            .anyMatch(ann -> ann.desc.equals(MixinAnnotations.UNIQUE)));
        };
    }

    protected static ClassNode generatedMixin(PatchEnvironment env, String originalName, String targetClass) {
        Type target = Type.getObjectType(targetClass);
        var matches = env.classGenerator().getGeneratedMixinClasses().values().stream()
                .filter(generated -> generated.originalName().equals(originalName))
                .map(MixinClassGenerator.GeneratedClass::node)
                .filter(node -> {
                    var mixin = AdapterUtil.getAnnotation(node.invisibleAnnotations, MixinAnnotations.MIXIN);
                    List<Type> targets = mixin == null ? null : AdapterUtil.getAnnotationValue(mixin, "value");
                    return targets != null && targets.contains(target);
                })
                .toList();
        assertEquals(1, matches.size(), "Generated mixins from " + originalName + " targeting " + targetClass);
        return matches.getFirst();
    }

    protected AssertCallback assertHasGeneratedMethod(String originalName, String targetClass) {
        return (patched, expected, env) -> {
            boolean callsPatched = generatedMixin(env, originalName, targetClass).methods.stream()
                    .filter(m -> m.visibleAnnotations != null && !m.visibleAnnotations.isEmpty())
                    .anyMatch(m -> StreamSupport.stream(m.instructions.spliterator(), false)
                            .anyMatch(insn -> insn instanceof MethodInsnNode call && call.name.equals(patched.name)
                                    && call.desc.equals(patched.desc)));
            Assertions.assertThat(callsPatched).as("Generated injector calls " + patched.name).isTrue();
        };
    }

    /// The generated class, if there is one, has neither the patched handler and its lambdas nor an injector that calls the handler
    protected AssertCallback assertNotRelocated(String targetClass) {
        return (patched, expected, env) -> {
            MixinClassGenerator.GeneratedClass generatedClass = env.classGenerator().getGeneratedMixinClasses()
                    .get(targetClass);
            if (generatedClass == null) {
                return;
            }
            List<String> leftovers = generatedClass.node().methods.stream()
                    .filter(m -> m.name.equals(patched.name) || m.name.startsWith("lambda$" + patched.name + "$")
                            || StreamSupport.stream(m.instructions.spliterator(), false)
                                    .anyMatch(insn -> insn instanceof MethodInsnNode call
                                            && call.name.equals(patched.name)))
                    .map(m -> m.name)
                    .toList();
            Assertions.assertThat(leftovers).as("Generated methods left by " + patched.name).isEmpty();
        };
    }

    protected AssertCallback assertLocalSelectors() {
        return (patched, expected, env) -> {
            Function<MethodNode, List<String>> selectors = method -> {
                List<String> values = new ArrayList<>();
                List<AnnotationNode>[] annotations = Objects.requireNonNullElseGet(method.invisibleParameterAnnotations,
                        () -> new List[0]);
                for (List<AnnotationNode> list : annotations) {
                    if (list != null) {
                        list.stream().filter(a -> a.desc.equals(MixinAnnotations.LOCAL))
                                .forEach(a -> values.add(String.valueOf(a.values)));
                    }
                }
                return values;
            };
            Assertions.assertThat(selectors.apply(patched)).as("@Local selectors").isEqualTo(selectors.apply(expected));
        };
    }

    /// The audit log of the patched method has an entry containing the text
    protected AssertCallback assertAudit(String text) {
        return (patched, expected, env) -> {
            boolean found = env.auditTrail().getAuditTrail().values().stream()
                    .filter(log -> log.originalMethod() != null && log.originalMethod().startsWith(patched.name + "("))
                    .flatMap(log -> log.entries().stream())
                    .anyMatch(entry -> entry.second().toString().contains(text));
            Assertions.assertThat(found).as("Audit log of " + patched.name + " contains \"" + text + "\"").isTrue();
        };
    }

    protected AssertCallback assertType() {
        return (patched, expected, env) -> {
            AnnotationNode patchedMethodAnn = patched.visibleAnnotations.getFirst();
            AnnotationNode expectedMethodAnn = expected.visibleAnnotations.getFirst();

            Assertions.assertThat(patchedMethodAnn.desc)
                    .as("Method Mixin Type")
                    .isEqualTo(expectedMethodAnn.desc);
        };
    }

    protected AssertCallback assertTargetMethod() {
        Function<AnnotationNode, List<String>> targetMethodExtractor = node -> new AnnotationHandle(node)
                .<List<String>>getValue("method")
                .map(AnnotationValueHandle::get)
                .orElseThrow();

        return (patched, expected, env) -> {
            AnnotationNode patchedMethodAnn = patched.visibleAnnotations.getFirst();
            AnnotationNode expectedMethodAnn = expected.visibleAnnotations.getFirst();

            Assertions.assertThat(targetMethodExtractor.apply(patchedMethodAnn))
                    .as("Method Targets")
                    .isEqualTo(targetMethodExtractor.apply(expectedMethodAnn));
        };
    }

    protected AssertCallback assertInjectionPoint() {
        Function<AnnotationNode, AtData> injectionPointExtractor = node -> new AnnotationHandle(node)
                .getNested("at")
                .flatMap(h -> AtData.parse(h, s -> s))
                .orElseThrow();

        return (patched, expected, env) -> {
            AnnotationNode patchedMethodAnn = patched.visibleAnnotations.getFirst();
            AnnotationNode expectedMethodAnn = expected.visibleAnnotations.getFirst();

            Assertions.assertThat(injectionPointExtractor.apply(patchedMethodAnn))
                    .as("Injection Point Annotation")
                    .isEqualTo(injectionPointExtractor.apply(expectedMethodAnn));
        };
    }

    protected AssertCallback assertExpression() {
        Function<MethodNode, List<String>> expressionExtractor = method -> method.invisibleAnnotations == null
                ? List.of()
                : method.invisibleAnnotations.stream()
                        .filter(ExpressionData::isExpressionAnnotation)
                        .map(MinecraftMixinPatchTest::describeAnnotation)
                        .toList();

        return (patched, expected, env) -> Assertions.assertThat(expressionExtractor.apply(patched))
                .as("Expression Annotations")
                .isEqualTo(expressionExtractor.apply(expected));
    }

    private static String describeAnnotation(Object value) {
        if (value instanceof AnnotationNode node) {
            List<String> values = new ArrayList<>();
            if (node.values != null) {
                for (int i = 0; i + 1 < node.values.size(); i += 2) {
                    values.add(node.values.get(i) + "=" + describeAnnotation(node.values.get(i + 1)));
                }
            }
            return node.desc + values;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(MinecraftMixinPatchTest::describeAnnotation).toList().toString();
        }
        return String.valueOf(value);
    }

    protected AssertCallback assertSliceRange() {
        BiFunction<String, AnnotationNode, Pair<String, String>> sliceExtractor = (name,
                node) -> new AnnotationHandle(node).getNested("slice")
                        .flatMap(ann -> ann.getNested(name))
                        .map(h -> {
                            String value = h.<String>getValue("value").orElseThrow().get();
                            String target = h.<String>getValue("target").orElseThrow().get();
                            return Pair.of(value, target);
                        })
                        .orElse(null);

        return (patched, expected, env) -> {
            AnnotationNode patchedMethodAnn = patched.visibleAnnotations.getFirst();
            AnnotationNode expectedMethodAnn = expected.visibleAnnotations.getFirst();

            Assertions.assertThat(sliceExtractor.apply("from", patchedMethodAnn))
                    .as("Slice From")
                    .isEqualTo(sliceExtractor.apply("from", expectedMethodAnn));

            Assertions.assertThat(sliceExtractor.apply("to", patchedMethodAnn))
                    .as("Slice To")
                    .isEqualTo(sliceExtractor.apply("to", expectedMethodAnn));
        };
    }

    protected AssertCallback assertIndex() {
        return (patched, expected, env) -> {
            AnnotationHandle patchedMethodAnn = new AnnotationHandle(patched.visibleAnnotations.getFirst());
            AnnotationHandle expectedMethodAnn = new AnnotationHandle(expected.visibleAnnotations.getFirst());

            Assertions.assertThat(patchedMethodAnn.<Integer>getValue("index").get().get())
                    .as("Index")
                    .isEqualTo(expectedMethodAnn.<Integer>getValue("index").get().get());
        };
    }

    protected AssertCallback assertTargetsConstant() {
        return (patched, expected, env) -> {
            AnnotationHandle patchedMethodAnn = new AnnotationHandle(patched.visibleAnnotations.getFirst());
            AnnotationHandle expectedMethodAnn = new AnnotationHandle(expected.visibleAnnotations.getFirst());

            assertTrue(patchedMethodAnn.getNested("at").isEmpty());
            assertTrue(patchedMethodAnn.getNested("constant").isPresent());

            Assertions.assertThat(patchedMethodAnn.getNested("constant").get().unwrap().values)
                    .as("Values")
                    .isEqualTo(expectedMethodAnn.getNested("constant").get().unwrap().values);
        };
    }
}
