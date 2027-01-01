import org.gradle.api.tasks.compile.JavaCompile

plugins {
    application
    alias(libs.plugins.shadow)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

application {
    mainClass.set("duplicity.apkverifier.Main")
}

dependencies {
    implementation(project(":apk-verifier"))
}

tasks {
    assemble {
        dependsOn(shadowJar)
    }

    shadowJar {
        archiveClassifier.set("all")
        manifest {
            attributes["Main-Class"] = "duplicity.apkverifier.Main"
        }
    }
}
