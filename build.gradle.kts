plugins {
    base
    alias(libs.plugins.spotless)
    alias(libs.plugins.moddev) apply false
}

subprojects {
    group = "org.sinytra.adapter"

    apply(plugin = "com.diffplug.spotless")

    repositories {
        mavenCentral()
        maven("https://libraries.minecraft.net")
        maven("https://maven.fabricmc.net")
    }

    spotless {
        ratchetFrom("04ba7879960435484bfafaf6fdbff4dfcb7fd395")
        java {
            target("src/**/*.java")
            eclipse("4.35").configFile(rootProject.file("codeformat/eclipse.xml"))
            importOrderFile(rootProject.file("codeformat/adapter.importorder"))
            removeUnusedImports()
            trimTrailingWhitespace()
            endWithNewline()
        }
    }

    plugins.withType<JavaPlugin> {
        extensions.configure<JavaPluginExtension> {
            toolchain.languageVersion.set(JavaLanguageVersion.of(25))
        }

        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
        }

        tasks.withType<Jar>().configureEach {
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
    }
}

tasks.check {
    dependsOn(":core:check", ":test:check")
}
