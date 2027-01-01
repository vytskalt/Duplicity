import com.android.tools.r8.CompilationMode
import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import com.android.tools.r8.utils.ArchiveResourceProvider
import org.gradle.jvm.tasks.Jar
import ru.vyarus.gradle.plugin.animalsniffer.AnimalSniffer
import java.io.File
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    // Fails the build if the patches file uses JDK APIs that do not exist on Android.
    alias(libs.plugins.animalsniffer)
}

group = "duplicity"

patches {
    about {
        name = "Duplicity Patches"
        description = "Patches for bypassing Play Integrity via Duplicity"
        source = "git@github.com:vytskalt/duplicity.git"
        website = "https://github.com/vytskalt/Duplicity"
        author = "vytskalt"
        contact = "vytskalt@protonmail.com"
        license = "GPLv3"
    }
}

// Separate configuration so gson is available at runtime for the
// generatePatchesList task but never bundled into the APK.
val patchListGeneratorClasspath = configurations.create("patchListGeneratorClasspath")

dependencies {
    compileOnly(libs.gson)
    patchListGeneratorClasspath(libs.gson)
    implementation(libs.morphe.patches.library)

    // Android API level 26 is the minimum API the patches are compiled for (see buildAndroid).
    signature(libs.android.api.signature) { artifact { type = "signature" } }
}

animalsniffer {
    // Checking only the compiled sources would miss bundled dependencies,
    // so the whole patches file is checked by checkAndroidApi below.
    sourceSets = emptyList()
}

// The Morphe patches plugin stamps manifests and the patch-classes zip entry with
// the current time. Normalize them so the .mpp files are byte-for-byte reproducible.
class NormalizeJarTimestampsAction(private val archiveFile: File) : Action<Task> {
    override fun execute(task: Task) {
        val file = archiveFile
        // 1980-02-01T00:00:00, matching Gradle's reproducible archive timestamp.
        val fixedTime = LocalDateTime.of(1980, 2, 1, 0, 0)
        val temp = File(file.parentFile, "${file.name}.tmp")

        ZipFile(file).use { zip ->
            ZipOutputStream(temp.outputStream()).use { out ->
                for (entry in zip.entries()) {
                    val normalized = ZipEntry(entry.name).apply {
                        method = ZipEntry.DEFLATED
                        timeLocal = fixedTime
                    }
                    out.putNextEntry(normalized)
                    if (!entry.isDirectory) {
                        zip.getInputStream(entry).use { it.copyTo(out) }
                    }
                    out.closeEntry()
                }
            }
        }

        if (!temp.renameTo(file)) {
            file.delete()
            check(temp.renameTo(file)) { "Failed to replace ${file.path}" }
        }
    }
}

tasks {
    val patchesFile = jar.flatMap { it.archiveFile }

    withType<Jar>().configureEach {
        manifest.attributes["Timestamp"] = "0"
    }

    named<Jar>("jar") {
        doLast(NormalizeJarTimestampsAction(patchesFile.get().asFile))
    }

    named("buildAndroid") {
        doLast(NormalizeJarTimestampsAction(patchesFile.get().asFile))
    }

    // Runs D8 on every class in the patches file (the patches and all bundled dependencies)
    // but outputs class files instead of dex, so the check sees the code as it runs on Android,
    // after D8 has replaced methods it backports such as List.of() and Optional.isEmpty().
    val desugarPatchesClasses = register("desugarPatchesClasses") {
        val classpath = sourceSets["main"].compileClasspath
        val output = layout.buildDirectory.file("animalsniffer/patches-desugared.jar")

        inputs.file(patchesFile)
        inputs.files(classpath)
        outputs.file(output)

        doLast {
            val patchesPath = patchesFile.get().asFile.toPath()
            val outputPath = output.get().asFile.toPath()

            D8.run(
                D8Command.builder()
                    .addProgramResourceProvider(ArchiveResourceProvider.fromArchive(patchesPath, true))
                    .addClasspathFiles(classpath.files.filter { it.exists() }.map { it.toPath() })
                    .setMode(CompilationMode.DEBUG)
                    .setMinApiLevel(26)
                    .setOutput(outputPath, OutputMode.ClassFile)
                    .build()
            )
        }
    }

    val extractPatchesClasses = register<Sync>("extractPatchesClasses") {
        from(desugarPatchesClasses.map { zipTree(it.outputs.files.singleFile) }) {
            include("**/*.class")
        }
        into(layout.buildDirectory.dir("animalsniffer/patches-classes"))
    }

    val checkAndroidApi = register<AnimalSniffer>("checkAndroidApi") {
        description = "Checks that the patches file only uses APIs available on Android."
        group = "verification"

        dependsOn(extractPatchesClasses)
        source(layout.buildDirectory.dir("animalsniffer/patches-classes"))
        classpath = sourceSets["main"].compileClasspath
        animalsnifferSignatures = configurations["signature"]
        animalsnifferClasspath = configurations["animalsniffer"]
        // Only used to show source lines in the report.
        sourcesDirs = sourceSets["main"].allSource.sourceDirectories
        reports.text.outputLocation = layout.buildDirectory.file("reports/animalsniffer/patches.text")
        reports.csv.outputLocation = layout.buildDirectory.file("reports/animalsniffer/patches.csv")
    }

    check {
        dependsOn(checkAndroidApi)
    }

    // buildAndroid does not depend on check.
    named("buildAndroid") {
        dependsOn(checkAndroidApi)
    }

    // Used by gradle-semantic-release-plugin.
    publish {
        dependsOn("generatePatchesList")
    }
}
