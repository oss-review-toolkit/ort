/*
 * Copyright (C) 2023 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: Apache-2.0
 * License-Filename: LICENSE
 */

import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm

import java.nio.charset.Charset
import java.nio.file.Files

import org.graalvm.buildtools.gradle.tasks.BuildNativeImageTask

import org.jetbrains.kotlin.buildtools.api.ExperimentalBuildToolsApi
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi

val javaLanguageVersion = project.property("javaLanguageVersion") as String
val libsCatalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

plugins {
    // Apply core plugins.
    application
    signing

    // Apply precompiled plugins.
    id("ort-kotlin-conventions")
    id("ort-publication-conventions")

    // Apply third-party plugins.
    id("org.graalvm.buildtools.native")
}

application {
    // As the Java version used at runtime is not generally known, only hard-code some uncritical options.
    applicationDefaultJvmArgs = listOf(
        "--add-opens", "java.base/java.io=ALL-UNNAMED",
        "--add-opens", "java.base/sun.nio.ch=ALL-UNNAMED",
        // Work around the Java2Shell vulnerability, see https://calif.io/java4shell.
        "-XX:-UseBASE64Intrinsics"
    )
}

mavenPublishing {
    // Note that "dokkaGenerateHtml" is simply an alias for the below task name.
    configure(KotlinJvm(JavadocJar.Dokka("dokkaGeneratePublicationHtml")))
}

graalvmNative {
    toolchainDetection = System.getenv("GRAALVM_HOME") == null

    agent {
        metadataCopy {
            inputTaskNames.add("run")
            outputDirectories.add("src/main/resources/META-INF/native-image/org.ossreviewtoolkit/cli")
            mergeWithExisting = true
        }
    }

    // For options see https://graalvm.github.io/native-build-tools/latest/gradle-plugin.html.
    binaries {
        named("main") {
            imageName = provider { application.applicationName }

            val initializeAtBuildTime = listOf(
                "ch.qos.logback",
                "ch.qos.logback.classic.Logger",
                "org.apache.sshd.common.file.root.RootedFileSystemProvider",
                "org.xml.sax.helpers"
            ).joinToString(separator = ",", prefix = "--initialize-at-build-time=")

            buildArgs.addAll(
                initializeAtBuildTime,
                "--parallelism=8",
                "-J-Xmx16g",
                "-Os"
            )

            excludeConfig.putAll(
                mapOf(
                    // JLine is shaded into kotlin-compiler-embeddable, rendering the configuration invalid. See
                    // https://youtrack.jetbrains.com/issue/KT-68829.
                    @OptIn(ExperimentalBuildToolsApi::class, ExperimentalKotlinGradlePluginApi::class)
                    "org.jetbrains.kotlin:kotlin-compiler-embeddable:${kotlin.compilerVersion.get()}" to
                        listOf("^/META-INF/native-image/org.jline/.*"),
                    // The contained "reflect-config.json" does not match the code of the AWS flavor of the Apache HTTP
                    // client.
                    "software.amazon.awssdk:apache-client:2.60.0" to
                        listOf("^/META-INF/native-image/software.amazon.awssdk/apache-client/.*")
                )
            )
        }
    }

    metadataRepository {
        enabled = true
    }
}

dependencies {
    implementation(enforcedPlatform(libsCatalog.findLibrary("kotlin-bom").get()))

    // This is not "runtimeOnly" as applications import "import ch.qos.logback.classic.Logger" to get the root logger.
    implementation(libsCatalog.findLibrary("logbackClassic").get())

    runtimeOnly(libsCatalog.findLibrary("log4j-to-slf4j").get())
}

tasks.withType<GenerateModuleMetadata>().configureEach {
    // Suppress the error about publishing dependencies to enforced platforms, which Gradle overzealously considers to
    // be a mistake, although it is completely fine to publish JARs for CLIs to Maven Central as a convenient
    // distribution channel for programmatic use.
    suppressedValidationErrors.add("enforced-platform")
}

tasks.named<BuildNativeImageTask>("nativeCompile") {
    doFirst {
        // Gradle's "Copy" task cannot handle symbolic links, see https://github.com/gradle/gradle/issues/3982. That is
        // why links contained in the GraalVM distribution archive get broken during provisioning and are replaced by
        // empty files. Address this by recreating the links in the toolchain directory.
        val graalvmHomeDir = System.getenv("GRAALVM_HOME")?.let { File(it) }
        val toolchainDir = graalvmHomeDir ?: run {
            val nativeImageLauncher = javaToolchains.launcherFor {
                languageVersion = JavaLanguageVersion.of(javaLanguageVersion)
                nativeImageCapable = true
            }

            options.get().javaLauncher = nativeImageLauncher

            nativeImageLauncher.get().executablePath.asFile.parentFile.run {
                if (name == "bin") parentFile else this
            }
        }

        val toolchainFiles = toolchainDir.walkTopDown().filter { it.isFile }
        val emptyFiles = toolchainFiles.filter { it.length() == 0L }

        // Find empty toolchain files that are named like other toolchain files and assume these should have been links.
        val links = toolchainFiles.mapNotNull { file ->
            emptyFiles.singleOrNull { it != file && it.name == file.name }?.let {
                file to it
            }
        }

        // Fix up symbolic links.
        links.forEach { (target, link) ->
            logger.quiet("Fixing up '$link' to link to '$target'.")

            if (link.delete()) {
                Files.createSymbolicLink(link.toPath(), target.toPath())
            } else {
                logger.warn("Unable to delete '$link'.")
            }
        }
    }
}

val appJar = tasks.named<Jar>("jar") {
    manifest {
        // Work around https://github.com/gradle/gradle/issues/32263.
        attributes["Main-Class"] = application.mainClass
    }
}

val pathingJar = tasks.register("pathingJar", Jar::class) {
    archiveClassifier = "pathing"

    manifest {
        // Work around the command line length limit on Windows when passing the classpath to Java, see
        // https://github.com/gradle/gradle/issues/1989.
        attributes["Class-Path"] = configurations.runtimeClasspath.get().sorted().joinToString(" ") { it.name }
    }
}

tasks.named<CreateStartScripts>("startScripts") {
    classpath = appJar.get().outputs.files + pathingJar.get().outputs.files

    doLast {
        // Append the plugin directory to the Windows classpath.
        val windowsScriptText = windowsScript.readText(Charset.defaultCharset())
        windowsScript.writeText(
            windowsScriptText.replace(
                Regex("""(set CLASSPATH=%APP_HOME%\\lib\\.*)"""), """$1;%APP_HOME%\\plugin\\*"""
            )
        )

        // Append the plugin directory to the Unix classpath.
        val unixScriptText = unixScript.readText(Charset.defaultCharset())
        unixScript.writeText(
            unixScriptText.replace(
                Regex($$"""(CLASSPATH=\$APP_HOME/lib/.*)"""), $$"""$1:\$APP_HOME/plugin/*"""
            )
        )
    }
}

distributions {
    main {
        contents {
            from(pathingJar) {
                into("lib")
            }
        }
    }
}

val distTar = tasks.named<Tar>("distTar") {
    compression = Compression.GZIP
}

val distZip = tasks.named<Zip>("distZip")

signing {
    val signingInMemoryKey = project.findProperty("signingInMemoryKey") as String?
    val signingInMemoryKeyPassword = project.findProperty("signingInMemoryKeyPassword") as String?

    if (signingInMemoryKey != null && signingInMemoryKeyPassword != null) {
        useInMemoryPgpKeys(signingInMemoryKey, signingInMemoryKeyPassword)
        sign(distTar.get())
        sign(distZip.get())
    }
}

tasks.named<JavaExec>("run") {
    System.getenv("TERM")?.also {
        val mode = it.substringAfter('-', "16color")
        environment("FORCE_COLOR" to mode)
    }

    System.getenv("COLORTERM")?.also {
        environment("FORCE_COLOR" to it)
    }
}
