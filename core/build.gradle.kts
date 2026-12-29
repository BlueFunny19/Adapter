plugins {
    `java-library`
    `maven-publish`
}

java {
    withSourcesJar()
}

dependencies {
    api(libs.datafixerupper)
    api(platform(libs.asm.bom))
    api(libs.asm.core)
    api(libs.asm.commons)
    api(libs.asm.tree)
    api(libs.asm.analysis)
    api(libs.asm.util)

    api(libs.guava)
    api(libs.slf4j)
    api(libs.mixin)
    implementation(libs.logging)
    compileOnly(libs.annotations)

    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.mixinextras)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
}

tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE")) {
        into("META-INF/licenses")
        rename { "Adapter.txt" }
    }
}

tasks.jar {
    manifest.attributes("Implementation-Version" to project.version)
}

publishing {
    publications {
        create<MavenPublication>("mavenJava") {
            from(components["java"])
        }
    }
}
