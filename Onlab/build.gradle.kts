plugins {
    id("java")
    id("application")
}

group = "org.example"
version = "1.0-SNAPSHOT"

repositories {
    mavenCentral()
    maven {
        name = "refinery-snapshots"
        url = uri("https://refinery.tools/maven/snapshots/")
    }
}

// A Refinery main-branch (SNAPSHOT) buildje az elso letoltes utan rogzitett marad, hogy a kiertekeles alatt
// minden modell ugyanazzal a Refinery-vel fusson. Frissites: gradlew --refresh-dependencies.
configurations.all {
    resolutionStrategy.cacheChangingModulesFor(365, "days")
}

application {
    mainClass = "org.thesis.Main"
}

// Usage: gradlew run --args="generate REQ_02" | "manual" | "benchmark" | "compare" | "all"
tasks.named<JavaExec>("run") {
    workingDir = projectDir
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    implementation(refinery.generator)
    implementation(refinery.gson)
    implementation(refinery.jcommander)
    implementation("org.apache.commons:commons-jexl3:3.3")
    implementation("org.json:json:20230227")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.15.2")
    implementation("org.slf4j:slf4j-simple:2.0.12")
}

tasks.test {
    useJUnitPlatform()
}