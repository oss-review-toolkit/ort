/*
 * Copyright (C) 2026 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.plugins.packagemanagers.gradleinspector

import io.kotest.core.spec.style.StringSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import java.io.File

import kotlin.time.Duration.Companion.minutes

import org.ossreviewtoolkit.model.DependencyGraph
import org.ossreviewtoolkit.model.PackageReference
import org.ossreviewtoolkit.model.config.AnalyzerConfiguration
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.Includes

private const val LAYERS = 40

class GradleDependencyGraphFunTest : StringSpec({
    "A deep dependency graph with many paths to the same dependencies is resolved".config(
        timeout = 5.minutes,
        // Interrupt the analysis on timeout, as it blocks while waiting for the Gradle daemon.
        blockingTest = true
    ) {
        // Each project depends on both projects of the next layer, so there are 2^LAYERS paths from the root project
        // to each project of the last layer. Unfolding the graph path by path would never finish.
        val graph = tempdir().apply { writeBuild(createLayers()) }.resolveDependencyGraph()

        graph.packages shouldHaveSize 2 * LAYERS
        graph.edges shouldHaveSize 4 * (LAYERS - 1)
    }

    "A deep dependency graph with a dependency cycle at the bottom is resolved".config(
        timeout = 5.minutes,
        blockingTest = true
    ) {
        // The dependencies of the projects in the cycle depend on the path to them, which must not prevent reusing the
        // dependencies of the projects above the cycle.
        val cycle = listOf("a$LAYERS" to "b$LAYERS", "b$LAYERS" to "a$LAYERS")
        val graph = tempdir().apply { writeBuild(createLayers() + cycle) }.resolveDependencyGraph()

        graph.packages shouldHaveSize 2 * LAYERS
        graph.edges shouldHaveSize 4 * (LAYERS - 1) + cycle.size
    }

    "A dependency cycle that is reached via different paths is cut on each path" {
        // The cycle between "a" and "c" is reached via "a" and via "b", so it gets cut at a different place for each.
        val edges = listOf("" to "a", "" to "b", "a" to "c", "b" to "c", "c" to "a")
        val graph = tempdir().apply { writeBuild(edges) }.resolveDependencyGraph()

        val scope = graph.createScopes().single { it.name == "runtimeClasspath" }

        scope.dependencies.render() shouldBe listOf(
            "a",
            "  c",
            "b",
            "  c",
            "    a"
        )
    }
})

/**
 * Return the edges between [LAYERS] layers of two projects each, where the root project depends on both projects of
 * the first layer, and each project depends on both projects of the next layer.
 */
private fun createLayers(): List<Pair<String, String>> {
    val layers = listOf(listOf("")) + (1..LAYERS).map { layer -> listOf("a$layer", "b$layer") }

    return layers.zipWithNext { layer, nextLayer ->
        layer.flatMap { project -> nextLayer.map { project to it } }
    }.flatten()
}

/**
 * Write a build to this directory whose projects have the dependencies given by [edges], which map the name of a
 * project to the name of a project it depends on. The root project is named by the empty string.
 */
private fun File.writeBuild(edges: List<Pair<String, String>>) {
    val projects = edges.flatMap { it.toList() }.filter { it.isNotEmpty() }.distinct()

    projects.forEach { resolve(it).mkdir() }
    resolve("settings.gradle").writeText("include ${projects.joinToString { "'$it'" }}\n")

    resolve("build.gradle").writeText(
        buildString {
            appendLine("allprojects {")
            appendLine("    apply plugin: 'java-library'")
            appendLine("    group = 'org.ossreviewtoolkit.gradle.example'")
            appendLine("    version = '1.0.0'")
            appendLine("}")

            edges.groupBy({ it.first }, { it.second }).forEach { (project, dependencies) ->
                appendLine("project(':$project').dependencies {")
                dependencies.forEach { appendLine("    implementation project(':$it')") }
                appendLine("}")
            }
        }
    )
}

private fun File.resolveDependencyGraph(): DependencyGraph {
    val managerResult = GradleInspectorFactory.create(javaVersion = "17").resolveDependencies(
        analysisRoot = this,
        definitionFiles = listOf(resolve("build.gradle")),
        excludes = Excludes.EMPTY,
        includes = Includes.EMPTY,
        analyzerConfig = AnalyzerConfiguration(),
        labels = emptyMap()
    )

    managerResult.projectResults.values.flatten().single().issues should beEmpty()

    return managerResult.dependencyGraph.shouldNotBeNull()
}

/** Render these package references and their dependencies as the lines of an indented tree, sorted by name. */
private fun Collection<PackageReference>.render(indent: String = ""): List<String> =
    sortedBy { it.id.name }.flatMap { listOf("$indent${it.id.name}") + it.dependencies.render("$indent  ") }
