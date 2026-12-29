package org.sinytra.adapter.patch.test.mc_26_3.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.GeneratorAdapter;
import org.objectweb.asm.commons.Method;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.FabricUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigSource;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.spongepowered.asm.mixin.transformer.Config;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.Extensions;
import org.spongepowered.asm.service.IClassBytecodeProvider;
import org.spongepowered.asm.service.IMixinService;
import org.spongepowered.asm.service.MixinService;
import org.spongepowered.asm.util.Annotations;
import sun.misc.Unsafe;

import org.sinytra.adapter.api.ClassLookup;
import org.sinytra.adapter.api.DynamicPatches;
import org.sinytra.adapter.api.MixinClassGenerator.GeneratedClass;
import org.sinytra.adapter.api.PatchEnvironment;
import org.sinytra.adapter.api.Patcher;
import org.sinytra.adapter.api.RefmapHolder;
import org.sinytra.adapter.model.constant.MixinAnnotations;

public class GuardedSuperRelocationTest {
    private static final String FIXTURE = Type.getInternalName(GuardedSuperRelocationTest.class);
    private static final String RUNTIME_FIXTURE = "org/sinytra/adapter/patch/test/fixture/GuardedSuperRelocation";
    private static final String BASE = FIXTURE + "$Base";
    private static final String ORIGIN = FIXTURE + "$Origin";
    private static final String HELPER = FIXTURE + "$Helper";
    private static final String MIXIN = "org/sinytra/adapter/patch/test/mc_26_3/guarded_super_mixin/GuardedSuperMixin";
    private static final String LONG_METHOD = "(J)J";

    @Test
    void appliesGuardedSuperCallWithoutChangingDispatchOrLeakingDepth() throws Throwable {
        ClassNode origin = readFixture(ORIGIN);
        ClassNode base = readFixture(BASE);
        ClassNode helper = readFixture(HELPER);
        ClassNode cleanOrigin = readFixture(ORIGIN);
        MethodNode cleanRoot = root(cleanOrigin);
        cleanRoot.instructions.clear();
        cleanRoot.localVariables = null;
        GeneratorAdapter cleanCode = new GeneratorAdapter(cleanRoot, cleanRoot.access, cleanRoot.name, cleanRoot.desc);
        cleanCode.loadArg(0);
        cleanCode.visitMethodInsn(Opcodes.INVOKESTATIC, HELPER, "consume", LONG_METHOD, false);
        cleanCode.returnValue();
        cleanCode.endMethod();
        cleanRoot.maxStack = 2;
        cleanRoot.maxLocals = 3;

        Map<String, ClassNode> dirtyClasses = Map.of(ORIGIN, origin, BASE, base, HELPER, helper);
        ClassLookup dirty = name -> Optional.ofNullable(dirtyClasses.get(name));
        ClassLookup clean = name -> ORIGIN.equals(name) ? Optional.of(cleanOrigin) : dirty.getClass(name);
        PatchEnvironment environment = PatchEnvironment.create(new RefmapHolder() {
            @Override
            public String remap(String mixin, String reference) {
                return reference;
            }

            @Override
            public void copyEntries(String from, String to) {
            }
        }, clean, dirty, null, FabricUtil.COMPATIBILITY_LATEST);
        ClassNode mixin = originalMixin();
        Patcher.builder(environment)
                .methodTransformers(DynamicPatches.methodTransformers(List.of()))
                .build().process(mixin);
        var generated = environment.classGenerator().getGeneratedMixinClasses().values();
        ClassNode guard = generatedMixin(generated, ORIGIN);
        ClassNode mirror = generatedMixin(generated, HELPER);

        applyMixins(List.of(base, origin, helper), Map.of(ORIGIN, List.of(mixin, guard), HELPER, List.of(mirror)));
        assertFalse(callsSuper(root(origin)), "Mixin must replace the guarded call site");
        assertTrue(origin.methods.stream().anyMatch(GuardedSuperRelocationTest::callsSuper),
                "MixinExtras must retain invokespecial in the operation bridge");

        var loader = runtimeLoader(dirtyClasses);
        Class<?> baseType = loader.loadClass(runtimeName(BASE).replace('/', '.'));
        Class<?> originType = loader.loadClass(runtimeName(ORIGIN).replace('/', '.'));
        Class<?> helperType = loader.loadClass(runtimeName(HELPER).replace('/', '.'));
        var constructor = originType.getConstructor(long.class);
        Object instance = constructor.newInstance(10L);
        Object other = constructor.newInstance(40L);
        var root = originType.getMethod("root", long.class);
        var step = helperType.getMethod("step", baseType, long.class);
        assertEquals(25L, root.invoke(instance, 2L), "the outer guard survives nested throws and returns");
        assertEquals(6L, root.invoke(instance, 6L), "another receiver is not guarded during this invocation");
        assertEquals(44L, root.invoke(other, 4L), "the handler uses the captured receiver");
        assertEquals(5L, step.invoke(null, instance, 5L), "a completed call leaves no guard");
        assertEquals(5L, step.invoke(null, baseType.getConstructor().newInstance(), 5L),
                "the shared helper can receive a non-origin object");
        var failure = assertThrows(InvocationTargetException.class, () -> root.invoke(instance, -90L));
        assertTrue(failure.getCause() instanceof IllegalArgumentException);
        assertEquals("negative input", failure.getCause().getMessage());
        assertEquals(5L, step.invoke(null, instance, 5L), "an escaping exception clears the guard");
        assertEquals(14L, root.invoke(instance, 4L), "a later guard can activate again");
    }

    private static ClassNode originalMixin() {
        var mixin = new ClassNode();
        mixin.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, MIXIN, null, BASE, null);
        var marker = mixin.visitAnnotation(MixinAnnotations.MIXIN, false);
        var targets = marker.visitArray("value");
        targets.visit(null, Type.getObjectType(ORIGIN));
        targets.visitEnd();
        marker.visitEnd();

        var adjust = new GeneratorAdapter(Opcodes.ACC_PRIVATE, new Method("adjust", LONG_METHOD), null, null, mixin);
        var annotation = adjust.visitAnnotation(MixinAnnotations.MODIFY_ARG, true);
        var methods = annotation.visitArray("method");
        methods.visit(null, "root" + LONG_METHOD);
        methods.visitEnd();
        var at = annotation.visitAnnotation("at", MixinAnnotations.AT);
        at.visit("value", "INVOKE");
        at.visit("target", "L" + HELPER + ";consume" + LONG_METHOD);
        at.visitEnd();
        annotation.visit("index", 0);
        annotation.visitEnd();
        adjust.loadThis();
        adjust.invokeVirtual(Type.getObjectType(BASE), new Method("bias", "()J"));
        adjust.loadArg(0);
        adjust.math(GeneratorAdapter.ADD, Type.LONG_TYPE);
        adjust.returnValue();
        adjust.visitMaxs(4, 3);
        adjust.visitEnd();
        return mixin;
    }

    private static void applyMixins(List<ClassNode> targets, Map<String, List<ClassNode>> mixinsByTarget)
            throws Throwable {
        // The harness has already entered Mixin's application phase. Apply these in-memory mixins without registering a
        // late global config: use the same TargetClassContext entry point and the launcher's active extensions.
        var unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        var lookupField = MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
        var lookup = (MethodHandles.Lookup) unsafe.getObject(unsafe.staticFieldBase(lookupField),
                unsafe.staticFieldOffset(lookupField));
        var env = MixinEnvironment.getCurrentEnvironment();
        var extensions = ((IMixinTransformer) env.getActiveTransformer()).getExtensions();
        String transformer = "org.spongepowered.asm.mixin.transformer.";
        var config = Config.create("guarded-super-relocation.mixins.json", (IMixinConfigSource) null).getConfig();
        Class<?> configType = config.getClass();
        Class<?> pluginType = Class.forName(transformer + "PluginHandle");
        Class<?> infoType = Class.forName(transformer + "MixinInfo");
        Class<?> contextType = Class.forName(transformer + "TargetClassContext");
        lookup.unreflect(configType.getDeclaredMethod("onSelect")).invoke(config);
        Object plugin = lookup.unreflectGetter(configType.getDeclaredField("plugin")).invoke(config);
        var newInfo = lookup.unreflectConstructor(infoType.getDeclaredConstructor(IMixinService.class,
                configType, String.class, pluginType, boolean.class, Extensions.class));
        var parseTargets = lookup.unreflect(infoType.getDeclaredMethod("parseTargets"));
        var validate = lookup.unreflect(infoType.getDeclaredMethod("validate"));
        var registerClass = lookup.unreflect(ClassInfo.class.getDeclaredMethod("fromClassNode", ClassNode.class));
        var newContext = lookup.unreflectConstructor(contextType.getDeclaredConstructor(MixinEnvironment.class,
                Extensions.class, String.class, String.class, ClassNode.class, SortedSet.class));
        var apply = lookup.unreflect(contextType.getDeclaredMethod("applyMixins"));
        for (ClassNode target : targets) {
            registerClass.invoke(target);
        }
        for (ClassNode target : targets) {
            List<ClassNode> mixins = mixinsByTarget.get(target.name);
            if (mixins == null) {
                continue;
            }
            SortedSet<Object> infos = new TreeSet<>();
            for (ClassNode mixin : mixins) {
                var provider = (IClassBytecodeProvider) Proxy.newProxyInstance(getLoader(),
                        new Class<?>[]{IClassBytecodeProvider.class}, (self, method, args) -> {
                            assertEquals(mixin.name.replace('/', '.'), args[0]);
                            return mixin;
                        });
                var service = (IMixinService) Proxy.newProxyInstance(getLoader(), new Class<?>[]{IMixinService.class},
                        (self, method, args) -> switch (method.getName()) {
                            case "getBytecodeProvider" -> provider;
                            case "getClassTracker" -> null;
                            default -> method.invoke(MixinService.getService(), args);
                        });
                Object info = newInfo.invoke(service, config, mixin.name.substring(mixin.name.lastIndexOf('/') + 1),
                        plugin, false, extensions);
                parseTargets.invoke(info);
                validate.invoke(info);
                infos.add(info);
            }
            Object context = newContext.invoke(env, extensions, UUID.randomUUID().toString(),
                    target.name.replace('/', '.'), target, infos);
            apply.invoke(context);
        }
    }

    private static ClassLoader runtimeLoader(Map<String, ClassNode> fixtures) {
        // FML reserves packages owned by the test mod for its transforming loader. Move only the
        // independent runtime copies, including all cross-fixture instructions and operation handles.
        var remapper = new SimpleRemapper(Map.of(BASE, runtimeName(BASE), ORIGIN, runtimeName(ORIGIN),
                HELPER, runtimeName(HELPER)));
        return new ClassLoader(getLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                ClassNode node = fixtures.get(templateName(name.replace('.', '/')));
                if (node == null) {
                    throw new ClassNotFoundException(name);
                }
                var writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
                    @Override
                    protected ClassLoader getClassLoader() {
                        return getLoader();
                    }

                    @Override
                    protected String getCommonSuperClass(String first, String second) {
                        return runtimeName(super.getCommonSuperClass(templateName(first), templateName(second)));
                    }
                };
                // They are ordinary standalone classes in this loader, not members of the JUnit test's nest.
                node.nestHostClass = null;
                node.innerClasses.removeIf(inner -> FIXTURE.equals(inner.outerName));
                node.accept(new ClassRemapper(writer, remapper));
                byte[] bytes = writer.toByteArray();
                return defineClass(name, bytes, 0, bytes.length);
            }
        };
    }

    private static String runtimeName(String name) {
        return name.startsWith(FIXTURE + "$") ? RUNTIME_FIXTURE + name.substring(FIXTURE.length()) : name;
    }

    private static String templateName(String name) {
        return name.startsWith(RUNTIME_FIXTURE + "$") ? FIXTURE + name.substring(RUNTIME_FIXTURE.length()) : name;
    }

    private static ClassLoader getLoader() {
        return GuardedSuperRelocationTest.class.getClassLoader();
    }

    private static ClassNode readFixture(String name) throws IOException {
        try (var input = getLoader().getResourceAsStream(name + ".class")) {
            assertNotNull(input, name);
            var node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static ClassNode generatedMixin(Iterable<GeneratedClass> generated, String target) {
        return StreamSupport.stream(generated.spliterator(), false)
                .map(GeneratedClass::node)
                .filter(node -> Annotations.<Type>getValue(Annotations.getInvisible(node, Mixin.class), "value", false)
                        .contains(Type.getObjectType(target)))
                .findFirst().orElseThrow(() -> new AssertionError("No generated mixin for " + target));
    }

    private static MethodNode root(ClassNode origin) {
        return origin.methods.stream().filter(method -> method.name.equals("root")).findFirst().orElseThrow();
    }

    private static boolean callsSuper(MethodNode method) {
        for (var instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESPECIAL
                    && call.owner.equals(BASE) && call.name.equals("forward") && call.desc.equals(LONG_METHOD)) {
                return true;
            }
        }
        return false;
    }

    public static class Base {
        public long forward(long value) {
            if (value == 2L) {
                try {
                    ((Origin) this).root(-90L);
                } catch (IllegalArgumentException expected) {
                    // The outer invocation is still guarded after the nested invocation fails.
                }
                return ((Origin) this).root(3L) + Helper.step(this, value);
            }
            if (value == 6L) {
                return Helper.step(new Origin(40L), value);
            }
            return Helper.step(this, value);
        }

        public long bias() {
            return 10L;
        }
    }

    public static final class Origin extends Base {
        private final long bias;

        public Origin(long bias) {
            this.bias = bias;
        }

        @Override
        public long bias() {
            return this.bias;
        }

        public long root(long value) {
            return super.forward(value);
        }

        @Override
        public long forward(long value) {
            throw new AssertionError("The original call must bypass the override");
        }
    }

    public static final class Helper {
        public static long step(Base receiver, long value) {
            return consume(value);
        }

        public static long consume(long value) {
            if (value < 0L) {
                throw new IllegalArgumentException("negative input");
            }
            return value;
        }
    }
}
