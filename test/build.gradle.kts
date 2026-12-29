import javax.xml.parsers.DocumentBuilderFactory

plugins {
    java
    alias(libs.plugins.moddev)
}

val testClasses = sourceSets.create("testClasses")
val cleanMinecraft = layout.buildDirectory.file("adapter/minecraft-clean.jar").get().asFile

neoForge {
    version = libs.versions.neoforge.get()
    additionalMinecraftArtifacts.put("vanillaDeobfuscated", cleanMinecraft)
    addModdingDependenciesTo(testClasses)
    mods { create("adapterTest") { sourceSet(sourceSets.test.get()) } }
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

// Failing to load the game-layer tests must not leave a green common-only build.
val testReports = tasks.test.flatMap { it.reports.junitXml.outputLocation }
tasks.check {
    doLast {
        val suite = "org.sinytra.adapter.patch.test.mc_26_3.mixin.DynamicMixinPatchTest"
        val report = testReports.get().file("TEST-$suite.xml").asFile
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report)
        val count = xml.getElementsByTagName("testcase").length
        val skipped = xml.getElementsByTagName("skipped").length
        check(count >= 24 && skipped == 0) { "Incomplete 26.3 mixin tests: $count discovered, $skipped skipped" }
    }
}