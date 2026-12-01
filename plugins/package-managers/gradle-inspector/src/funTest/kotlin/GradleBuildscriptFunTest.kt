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
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.containExactlyInAnyOrder
import io.kotest.matchers.should

import org.ossreviewtoolkit.analyzer.resolveSingleProject
import org.ossreviewtoolkit.model.toYaml
import org.ossreviewtoolkit.utils.test.getAssetFile
import org.ossreviewtoolkit.utils.test.matchExpectedResult

class GradleBuildscriptFunTest : StringSpec({
    val definitionFile = getAssetFile("projects/synthetic/gradle-buildscript/build.gradle")
    val projectScopeNames = listOf(
        "compileClasspath",
        "runtimeClasspath",
        "testCompileClasspath",
        "testRuntimeClasspath"
    )

    "Build script dependencies are reported in dedicated scopes if enabled" {
        val expectedResultFile = getAssetFile("projects/synthetic/gradle-buildscript-expected-output.yml")

        val result = GradleInspectorFactory.create(javaVersion = "17", resolveBuildScriptDependencies = true)
            .resolveSingleProject(definitionFile, resolveScopes = true)

        result.toYaml() should matchExpectedResult(expectedResultFile, definitionFile)
    }

    "Settings script dependencies are only reported for the root project" {
        val subDefinitionFile = getAssetFile("projects/synthetic/gradle-buildscript/sub/build.gradle")

        val result = GradleInspectorFactory.create(javaVersion = "17", resolveBuildScriptDependencies = true)
            .resolveSingleProject(subDefinitionFile, resolveScopes = true)

        result.project.scopes.map { it.name } should containExactlyInAnyOrder("buildscript:classpath")
        result.issues should beEmpty()
    }

    "Build script dependencies are not reported by default" {
        val result = GradleInspectorFactory.create(javaVersion = "17")
            .resolveSingleProject(definitionFile, resolveScopes = true)

        result.project.scopes.map { it.name } should containExactlyInAnyOrder(projectScopeNames)
        result.issues should beEmpty()
    }

    "Build script scopes can be excluded" {
        val result = GradleInspectorFactory.create(javaVersion = "17", resolveBuildScriptDependencies = true)
            .resolveSingleProject(definitionFile, excludedScopes = setOf("buildscript:.*"), resolveScopes = true)

        result.project.scopes.map { it.name } should containExactlyInAnyOrder(projectScopeNames)
        result.issues should beEmpty()
    }
})
