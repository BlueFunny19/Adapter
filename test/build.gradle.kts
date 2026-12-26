plugins {
    java
    alias(libs.plugins.moddev)
}

val testClasses: SourceSet by sourceSets.creating
val cleanMinecraft = layout.buildDirectory.file("connector/minecraft-renamed.jar").get().asFile

neoForge {
    version = libs.versions.neoforge.get()
    additionalMinecraftArtifacts.put("vanillaDeobfuscated", cleanMinecraft)

    mods {
        create("adapterTest") {
            sourceSet(sourceSets.test.get())
        }
    }

    unitTest {
        enable()
        testedMod.set(mods.named("adapterTest"))
    }
}

configurations.named(testClasses.compileClasspathConfigurationName) {
    extendsFrom(configurations.testCompileClasspath.get())
}

dependencies {
    testImplementation(project(":core"))
    "neoForgeTestLibraries"(project(":core")) {
        isTransitive = false
    }

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertj)
    testRuntimeOnly(libs.junit.launcher)
    testRuntimeOnly(testClasses.output)
}

tasks.named<JavaCompile>(testClasses.compileJavaTaskName) {
    options.compilerArgs.add("-parameters")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("adapter.clean.path", cleanMinecraft)
    inputs.file(cleanMinecraft)
}
