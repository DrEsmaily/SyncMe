import extension.setupDependencyInjection
import extension.testCommonDependencies
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */
plugins {
    id("io.element.android-compose-library")
    alias(libs.plugins.kotlin.serialization)
}

abstract class BuildTinyAsrJniTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildScript: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val cargoToml: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val rustSrcDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val includeDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val jniDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun build() {
        val script = buildScript.get().asFile
        val outDir = outputDirectory.get().asFile
        execOperations.exec {
            commandLine("bash", script.absolutePath, outDir.absolutePath)
        }
    }
}

android {
    namespace = "io.element.android.libraries.voiceplayer.impl"
}

val buildTinyAsrJniLibs = tasks.register<BuildTinyAsrJniTask>("buildTinyAsrJniLibs") {
    description = "Cross-compiles vendored TinyASR (Rust) and C JNI bridge into arm64-v8a/libtinyasr_jni.so"
    buildScript.set(rootProject.layout.projectDirectory.file("tools/tinyasr/build-android-jni.sh"))
    cargoToml.set(rootProject.layout.projectDirectory.file("third_party/tinyasr/Cargo.toml"))
    rustSrcDir.set(rootProject.layout.projectDirectory.dir("third_party/tinyasr/src"))
    includeDir.set(rootProject.layout.projectDirectory.dir("third_party/tinyasr/include"))
    jniDir.set(rootProject.layout.projectDirectory.dir("third_party/tinyasr/jni"))
    outputDirectory.set(layout.buildDirectory.dir("generated/tinyasr-jniLibs"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(
            buildTinyAsrJniLibs,
            BuildTinyAsrJniTask::outputDirectory,
        )
    }
}

setupDependencyInjection()

dependencies {
    api(projects.libraries.voiceplayer.api)

    implementation(projects.libraries.architecture)
    implementation(projects.libraries.core)
    implementation(projects.libraries.di)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.mediaplayer.api)
    implementation(projects.libraries.preferences.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.uiUtils)
    implementation(projects.services.analytics.api)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    implementation(libs.timber)

    testCommonDependencies(libs)
    testImplementation(libs.coroutines.core)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.mediaplayer.test)
    testImplementation(projects.services.analytics.test)
}
