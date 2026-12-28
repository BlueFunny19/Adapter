package org.sinytra.adapter.patch.test_main.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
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
import org.junit.jupiter.api.AfterAll;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.slf4j.Logger;

import org.sinytra.adapter.analysis.compare.InsnComparator;
import org.sinytra.adapter.api.ClassLookup;
import org.sinytra.adapter.api.MixinClassGenerator;
import org.sinytra.adapter.api.PatchEnvironment;
import org.sinytra.adapter.api.ZipClassLookup;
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
            String newClassName,
            AssertCallback... assertions) throws Exception {
        final LoadResult result = load(className, List.of(testName));

        final ClassNode outputClass = newClassName != null
                ? Objects.requireNonNull(result.env().classGenerator().getGeneratedMixinClasses().get(newClassName),
                        "Missing generated class").node()
                : result.patched;

        final MethodNode patched = outputClass.methods
                .stream().filter(m -> m.name.equals(testName))
                .findFirst().orElse(null);
        final MethodNode expected = result.expected.methods
                .stream().filter(m -> m.name.equals(testName + "Expected"))
                .findFirst().orElse(null);
        assertNotNull(patched, testName);
        assertNotNull(expected, testName + "Expected");

        LOGGER.info("Patched node: \n{}", AdapterUtil.methodNodeToString(patched));

        // javac names the two fixture methods' synthetic lambdas independently.
        // A patch must still call the exact bootstrap target from the input handler.
        var expectedLambdas = lambdas(expected).iterator();
        if (expectedLambdas.hasNext()) {
            var original = result.expected.methods.stream().filter(m -> m.name.equals(testName)).findFirst()
                    .orElseThrow();
            var inputs = lambdas(original).iterator();
            expectedLambdas.forEachRemaining(dynamic -> {
                Handle handle = (Handle) dynamic.bsmArgs[1];
                Handle input = (Handle) inputs.next().bsmArgs[1];
                dynamic.bsmArgs[1] = new Handle(handle.getTag(), handle.getOwner(), input.getName(), handle.getDesc(),
                        handle.isInterface());
            });
        }
        assertInstructions(patched, expected);

        Assertions.assertThat(patched.localVariables)
                .as("LVT")
                .usingElementComparator(Comparator.<LocalVariableNode>comparingInt(n -> n.index)
                        .thenComparing(n -> n.name)
                        .thenComparing((a, b) -> {
                            if (newClassName != null && a.desc.contains(newClassName) && b.desc.contains(className)) {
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

        assertEquals(patched.desc, expected.desc, "Field types differ");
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

    private static Stream<InvokeDynamicInsnNode> lambdas(MethodNode method) {
        return StreamSupport.stream(method.instructions.spliterator(), false)
                .filter(InvokeDynamicInsnNode.class::isInstance)
                .map(InvokeDynamicInsnNode.class::cast)
                .filter(indy -> indy.bsmArgs.length > 1 && indy.bsmArgs[1] instanceof Handle handle
                        && handle.getName().startsWith("lambda$" + method.name + "$"));
    }

    private static List<AbstractInsnNode> instructions(MethodNode method) {
        return StreamSupport.stream(method.instructions.spliterator(), false)
                .filter(insn -> insn.getOpcode() >= 0).toList();
    }

    // Line breaks introduce labels too. Compare control flow by executable instruction index instead.
    private static List<Integer> branchTargets(MethodNode method) {
        var positions = new HashMap<LabelNode, Integer>();
        var targets = new ArrayList<LabelNode>();
        int index = 0;
        for (var insn : method.instructions) {
            if (insn instanceof LabelNode label) {
                positions.put(label, index);
            } else if (insn.getOpcode() >= 0) {
                index++;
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
        return targets.stream().map(label -> Objects.requireNonNull(positions.get(label))).toList();
    }

    protected static void assertInstructions(MethodNode patched, MethodNode expected) {
        var actual = instructions(patched);
        var reference = instructions(expected);
        assertEquals(reference.size(), actual.size(), "Instruction count");
        for (int i = 0; i < actual.size(); i++) {
            assertTrue(InsnComparator.insnEqual(reference.get(i), actual.get(i)), "Instruction " + i);
        }
        assertEquals(branchTargets(expected), branchTargets(patched), "Branch targets");
        assertEquals(expected.tryCatchBlocks.stream().map(block -> block.type).toList(),
                patched.tryCatchBlocks.stream().map(block -> block.type).toList(), "Catch types");
    }

    public record LoadResult(PatchEnvironment env, ClassNode patched, ClassNode expected) {
    }

    public static ClassNode loadClass(String name) throws IOException {
        final ClassNode n = new ClassNode();
        try (final InputStream is = MinecraftMixinPatchTest.class.getClassLoader()
                .getResourceAsStream(name + ".class")) {
            new ClassReader(is).accept(n, 0);
        }
        return n;
    }

    private static ZipFile cleanJar;

    @AfterAll
    static void closeCleanJar() throws IOException {
        if (cleanJar != null) {
            cleanJar.close();
        }
    }

    protected static ClassLookup createCleanLookup() {
        Path cleanPath = Optional.ofNullable(System.getProperty("adapter.clean.path"))
                .map(Path::of)
                .orElseThrow(() -> new RuntimeException("Could not determine clean minecraft artifact path"));
        try {
            cleanJar = new ZipFile(cleanPath.toFile());
            return new ZipClassLookup(cleanJar);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    protected static ClassLookup createDirtyLookup() {
        return name -> {
            try {
                final ClassNode node = new ClassNode();
                new ClassReader(name).accept(node, 0);
                return Optional.of(node);
            } catch (Exception exception) {
                return Optional.empty();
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

    protected AssertCallback assertHasGeneratedMethod(String targetClass) {
        return (patched, expected, env) -> {
            MixinClassGenerator.GeneratedClass generatedClass = env.classGenerator().getGeneratedMixinClasses()
                    .get(targetClass);
            assertNotNull(generatedClass, "Missing generated class for " + targetClass);
            boolean callsPatched = generatedClass.node().methods.stream()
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
