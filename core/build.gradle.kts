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

    implementation(libs.logging)
    implementation(libs.guava)
    implementation(libs.slf4j)
    implementation(libs.mixin)
    compileOnly(libs.annotations)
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
