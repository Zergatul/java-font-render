plugins {
    `java-library`
    `java-test-fixtures`
}

group = "com.zergatul"

repositories {
    mavenCentral()
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

// Desktop tool for inspecting glyphs. It is not a part of the library artifact.
val viewer = sourceSets.create("viewer") {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

tasks.register<JavaExec>("viewer") {
    group = "application"
    description = "Opens the glyph viewer. Pass a font file with --args."
    classpath = viewer.runtimeClasspath
    mainClass = "com.zergatul.font.ttf.Viewer"
}

testing {
    suites {
        withType<JvmTestSuite>().configureEach {
            useJUnitJupiter("5.11.4")
        }

        register<JvmTestSuite>("comparisonTest") {
            dependencies {
                implementation(project())
                implementation(testFixtures(project()))
            }

            targets.configureEach {
                testTask.configure {
                    systemProperty("java.awt.headless", "true")
                    shouldRunAfter(tasks.test)
                }
            }
        }

        register<JvmTestSuite>("viewerTest") {
            dependencies {
                implementation(project())
                implementation(viewer.output)
            }

            targets.configureEach {
                testTask.configure {
                    systemProperty("java.awt.headless", "true")
                    shouldRunAfter(tasks.test)
                }
            }
        }
    }
}

tasks.check {
    dependsOn(testing.suites.named("viewerTest"))
}
