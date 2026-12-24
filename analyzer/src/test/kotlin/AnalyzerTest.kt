/*
 * Copyright (C) 2025 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.analyzer

import io.kotest.core.spec.style.WordSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import java.io.File
import java.io.IOException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

import org.ossreviewtoolkit.analyzer.Analyzer.ManagedFileInfo
import org.ossreviewtoolkit.model.OrtResult
import org.ossreviewtoolkit.model.ProjectAnalyzerResult
import org.ossreviewtoolkit.model.config.AnalyzerConfiguration
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.Includes
import org.ossreviewtoolkit.model.config.RepositoryConfiguration
import org.ossreviewtoolkit.plugins.api.PluginConfig
import org.ossreviewtoolkit.plugins.api.PluginDescriptor

class AnalyzerTest : WordSpec({
    "analyze()" should {
        "call afterResolution() even if resolveDependencies() throws" {
            val analyzerConfig = AnalyzerConfiguration()
            val repoConfig = RepositoryConfiguration()
            val analyzer = Analyzer(analyzerConfig)
            val analysisRoot = File(".").absoluteFile

            val manager = DummyPackageManager()

            val info = ManagedFileInfo(
                analyzerRoot = analysisRoot,
                managedFiles = mapOf(manager to listOf(analysisRoot.resolve("Dummy"))),
                repositoryConfiguration = repoConfig
            )

            analyzer.analyze(info)

            manager.calls should containExactly("beforeResolution", "resolveDependencies", "afterResolution")
        }

        "pass the environment to the package manager" {
            val manager = DummyPackageManager()
            val environment = mapOf("NAME" to "value")

            analyze(tempdir(), manager, environment)

            manager.environments shouldBe mapOf(
                "mapDefinitionFiles" to environment,
                "beforeResolution" to environment,
                "resolveDependencies" to environment
            )
        }

        "pass an empty environment to the package manager by default" {
            val manager = DummyPackageManager()
            val analysisRoot = tempdir().apply { resolve("Dummy").createNewFile() }
            val analyzer = Analyzer(AnalyzerConfiguration())

            analyzer.analyze(analyzer.findManagedFiles(analysisRoot, listOf(DummyPackageManagerFactory(manager))))

            manager.environments shouldBe mapOf(
                "mapDefinitionFiles" to emptyMap(),
                "beforeResolution" to emptyMap(),
                "resolveDependencies" to emptyMap()
            )
        }

        "keep the environments of concurrent analyses apart" {
            // Make both analyses wait for each other to ensure that they actually overlap.
            val barrier = CyclicBarrier(2)
            val managers = List(2) { DummyPackageManager { barrier.await(30, TimeUnit.SECONDS) } }
            val analysisRoots = List(2) { tempdir() }

            withContext(Dispatchers.IO) {
                managers.mapIndexed { index, manager ->
                    async { analyze(analysisRoots[index], manager, mapOf("INDEX" to "$index")) }
                }.awaitAll()
            }

            managers.forEachIndexed { index, manager ->
                manager.environments shouldBe mapOf(
                    "mapDefinitionFiles" to mapOf("INDEX" to "$index"),
                    "beforeResolution" to mapOf("INDEX" to "$index"),
                    "resolveDependencies" to mapOf("INDEX" to "$index")
                )
            }
        }

        "record relevant variables from the environment" {
            val environment = mapOf("ANDROID_HOME" to "given", "IRRELEVANT" to "given")

            val result = analyze(tempdir(), DummyPackageManager(), environment)

            result.analyzer.shouldNotBeNull {
                this.environment.variables["ANDROID_HOME"] shouldBe "given"
                this.environment.variables.keys.contains("IRRELEVANT") shouldBe false
            }
        }
    }
})

private fun analyze(analysisRoot: File, manager: PackageManager, environment: Map<String, String>): OrtResult {
    analysisRoot.resolve("Dummy").createNewFile()

    val analyzer = Analyzer(AnalyzerConfiguration())
    val info = analyzer.findManagedFiles(
        analysisRoot,
        listOf(DummyPackageManagerFactory(manager)),
        environment = environment
    )

    return analyzer.analyze(info)
}

private class DummyPackageManagerFactory(private val manager: PackageManager) : PackageManagerFactory {
    override val descriptor = manager.descriptor

    override fun create(config: PluginConfig) = manager
}

private class DummyPackageManager(private val onResolve: () -> Unit = {}) : PackageManager("Project") {
    override val descriptor = PluginDescriptor("Dummy", "Dummy", "A dummy package manager.")
    override val globsForDefinitionFiles = listOf("Dummy")
    val calls = mutableListOf<String>()
    val environments = mutableMapOf<String, Map<String, String>>()

    override fun mapDefinitionFiles(
        analysisRoot: File,
        definitionFiles: List<File>,
        analyzerConfig: AnalyzerConfiguration,
        environment: Map<String, String>
    ): List<File> {
        environments["mapDefinitionFiles"] = environment
        return definitionFiles
    }

    override fun beforeResolution(
        analysisRoot: File,
        definitionFiles: List<File>,
        analyzerConfig: AnalyzerConfiguration,
        environment: Map<String, String>
    ) {
        calls += "beforeResolution"
        environments["beforeResolution"] = environment
    }

    override fun resolveDependencies(
        analysisRoot: File,
        definitionFile: File,
        excludes: Excludes,
        includes: Includes,
        analyzerConfig: AnalyzerConfiguration,
        labels: Map<String, String>,
        environment: Map<String, String>
    ): List<ProjectAnalyzerResult> {
        calls += "resolveDependencies"
        environments["resolveDependencies"] = environment
        onResolve()
        throw IOException()
    }

    override fun afterResolution(analysisRoot: File, definitionFiles: List<File>) {
        calls += "afterResolution"
    }
}
