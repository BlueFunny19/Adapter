package org.sinytra.adapter.api;

import java.util.Map;

import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.tree.ClassNode;

public interface MixinClassGenerator {
    record GeneratedClass(String originalName, String generatedName, ClassNode node) {
    }

    Map<String, GeneratedClass> getGeneratedMixinClasses();

    ClassNode getOrGenerateMixinClass(ClassNode original, String targetClass, @Nullable String parent);
}
