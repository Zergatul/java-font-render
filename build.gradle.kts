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
    }
}
