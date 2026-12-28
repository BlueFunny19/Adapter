import javax.xml.parsers.DocumentBuilderFactory

plugins {
    java
    alias(libs.plugins.moddev)
}

val testClasses: SourceSet by sourceSets.creating
val cleanMinecraft = layout.buildDirectory.file("connector/minecraft-renamed.jar").get().asFile

neoForge {
    // The MaceItem return ordinal changes only in the recompiled game jar.
    enable {
        version = libs.versions.neoforge.get()
        isDisableRecompilation = false
    }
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

// Gradle can succeed when only the common tests were discovered.
val testReports = tasks.test.flatMap { it.reports.junitXml.outputLocation }
tasks.check {
    doLast {
        val suite = "org.sinytra.adapter.patch.test.mc_1_21_1.mixin.DynamicMixinPatchTest"
        val report = testReports.get().file("TEST-$suite.xml").asFile
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(report)
        val cases = xml.getElementsByTagName("testcase")
        val names = (0 until cases.length).map { cases.item(it).attributes.getNamedItem("name").nodeValue }
        val required = setOf(
            "testModifiedReturnIndex()",
            "testUpdatedInjectionPointModifyExprValConst()",
            "testSyntheticInstanceofRemovesRedundantRedirect()",
            "testRollbackMove()",
            "testRollbackMirror()"
        )
        val missing = required - names.toSet()
        val skipped = xml.getElementsByTagName("skipped").length
        check(names.size >= 61 && skipped == 0 && missing.isEmpty()) {
            "Incomplete 1.21.1 mixin test coverage: ${names.size} discovered, $skipped skipped, missing $missing"
        }
    }
}
