import java.security.MessageDigest
import javax.inject.Inject

plugins {
    `java-library`
    `java-test-fixtures`
}

group = "com.zergatul"

repositories {
    mavenCentral()
    // Official HarfBuzz builds, which are used by nothing but the comparison tests. This repository has nothing else.
    exclusiveContent {
        forRepository {
            ivy {
                name = "HarfBuzz releases"
                url = uri("https://github.com/harfbuzz/harfbuzz/releases/download")
                patternLayout { artifact("[revision]/[module]-[revision].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeGroup("harfbuzz") }
    }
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

// Optional FreeType renderer of the viewer. Nothing resolves or compiles it unless -PfreeType or freeTypeTest is used.
val freeType = sourceSets.create("freeType") {
    compileClasspath += sourceSets.main.get().output + viewer.output
}
val lwjglVersion = providers.gradleProperty("lwjglVersion").getOrElse("3.4.3")
val lwjglNatives = providers.gradleProperty("lwjglNatives").getOrElse(run {
    val system = System.getProperty("os.name")
    val platform = when {
        system.startsWith("Windows") -> "natives-windows"
        system.startsWith("Mac") -> "natives-macos"
        else -> "natives-linux"
    }
    if (System.getProperty("os.arch") == "aarch64") "$platform-arm64" else platform
})
dependencies {
    for (module in listOf("lwjgl", "lwjgl-freetype")) {
        freeType.implementationConfigurationName("org.lwjgl:$module:$lwjglVersion")
        freeType.runtimeOnlyConfigurationName("org.lwjgl:$module:$lwjglVersion:$lwjglNatives")
    }
}
val lwjglArguments = listOf(
    // LWJGL loads its libraries with JNI and uses sun.misc.Unsafe.
    "--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow",
)

tasks.register<JavaExec>("viewer") {
    group = "application"
    description = "Opens the glyph viewer. Pass a font file with --args, and -PfreeType to compare hinted glyphs."
    classpath = viewer.runtimeClasspath
    mainClass = "com.zergatul.font.ttf.Viewer"
    if (providers.gradleProperty("freeType").isPresent) {
        classpath += freeType.runtimeClasspath
        jvmArgs(lwjglArguments)
    }
}

tasks.register<JavaExec>("hintCensus") {
    group = "verification"
    description = "Counts the TrueType instructions in font files. Pass files, directories or --installed with --args."
    classpath = viewer.runtimeClasspath
    mainClass = "com.zergatul.font.ttf.HintCensusTool"
}

// Reference shaper for the comparison tests. It is only resolved when they run.
val harfBuzzVersion = "15.2.0"
val harfBuzzSha256 = "43c087782785cb87eb487e4347daa48952983551ab66a497fef680717c43f671"
val harfBuzz = configurations.create("harfBuzz") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    harfBuzz("harfbuzz:harfbuzz-win64:$harfBuzzVersion@zip")
}

/** Checks the archive before anything in it is used, and extracts only hb-shape and its libraries. */
abstract class ExtractHarfBuzz @Inject constructor(
    private val archives: ArchiveOperations,
    private val files: FileSystemOperations,
) : DefaultTask() {

    /** Empty if the archive is not available offline. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val archive: ConfigurableFileCollection

    @get:Input
    abstract val sha256: Property<String>

    @get:OutputDirectory
    abstract val directory: DirectoryProperty

    @TaskAction
    fun extract() {
        files.delete { delete(directory.asFileTree) }
        if (archive.isEmpty) {
            return
        }
        val file = archive.singleFile
        val actual = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toHexString()
        if (actual != sha256.get()) {
            throw GradleException("Wrong checksum of $file: expected ${sha256.get()}, but it is $actual")
        }
        files.copy {
            from(archives.zipTree(file))
            include("*/hb-shape.exe", "*/*.dll")
            eachFile { path = name }
            includeEmptyDirs = false
            into(directory)
        }
    }
}

val extractHarfBuzz = tasks.register<ExtractHarfBuzz>("extractHarfBuzz") {
    description = "Downloads the pinned HarfBuzz build for the comparison tests, unless it is cached."
    val offline = gradle.startParameter.isOffline
    // Offline, a missing archive skips the tests that need it. Otherwise a failed download is an error.
    archive.from(harfBuzz.incoming.artifactView { lenient(offline) }.files)
    sha256 = harfBuzzSha256
    directory = layout.buildDirectory.dir("harfbuzz/$harfBuzzVersion")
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
                implementation("com.google.code.gson:gson:2.13.2")
            }

            targets.configureEach {
                testTask.configure {
                    systemProperty("java.awt.headless", "true")
                    shouldRunAfter(tasks.test)
                    // Tests that ask for it run in parallel. Each can hold a large font collection in memory.
                    maxHeapSize = "1g"
                    systemProperty("junit.jupiter.execution.parallel.enabled", "true")
                    systemProperty("junit.jupiter.execution.parallel.config.strategy", "fixed")
                    systemProperty("junit.jupiter.execution.parallel.config.fixed.parallelism", "4")
                    outputs.upToDateWhen { false } // It also depends on the installed fonts.
                    providers.gradleProperty("comparisonFonts").orNull?.let {
                        systemProperty("comparisonFonts", file(it).path)
                    }
                    // Checkout of fontTools, the reference for the parsers of CFF and variation tables.
                    providers.gradleProperty("fontTools").orNull?.let {
                        systemProperty("fontTools", file(it).path)
                    }

                    val override = providers.gradleProperty("hbShape").orNull?.let { file(it) }
                    val platform = System.getProperty("os.name") + " " + System.getProperty("os.arch")
                    val directory = extractHarfBuzz.flatMap { it.directory }
                    val isSupported = platform.startsWith("Windows") && platform.endsWith("amd64")
                    if (override == null && isSupported) {
                        inputs.dir(directory).withPathSensitivity(PathSensitivity.RELATIVE)
                    }
                    doFirst {
                        val executable = override ?: directory.get().file("hb-shape.exe").asFile
                        val problem = when {
                            override != null || isSupported && executable.exists() -> null
                            isSupported -> "HarfBuzz $harfBuzzVersion is not cached for offline use"
                            else -> "There is no pinned HarfBuzz build for $platform"
                        }
                        if (problem == null) {
                            systemProperty("hbShape", executable.path)
                        } else {
                            logger.warn("Skipping the comparison with HarfBuzz: $problem")
                            systemProperty("hbShape.unavailable", problem)
                        }
                    }
                }
            }
        }

        // Not a part of check, because it needs the native library.
        register<JvmTestSuite>("freeTypeTest") {
            dependencies {
                implementation(project())
                implementation(testFixtures(project()))
                implementation(viewer.output)
            }
            sources.compileClasspath += freeType.compileClasspath // Some tests read native outlines directly.

            targets.configureEach {
                testTask.configure {
                    description = "Tests the optional FreeType renderer of the viewer with its native library."
                    classpath += freeType.runtimeClasspath
                    jvmArgs(lwjglArguments)
                    systemProperty("java.awt.headless", "true")
                    shouldRunAfter(tasks.test)
                    providers.gradleProperty("comparisonFonts").orNull?.let {
                        systemProperty("comparisonFonts", file(it).path)
                        maxHeapSize = "1g"
                        outputs.upToDateWhen { false }
                    }
                }
            }
        }

        register<JvmTestSuite>("viewerTest") {
            dependencies {
                implementation(project())
                implementation(testFixtures(project()))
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
