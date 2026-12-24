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
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import org.ossreviewtoolkit.model.config.AnalyzerConfiguration
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.Includes

class GradleEnvironmentFunTest : StringSpec({
    "A project property is read from the given environment" {
        val projectDir = tempdir()
        projectDir.resolve("settings.gradle").writeText("rootProject.name = 'environment'\n")
        val definitionFile = projectDir.resolve("build.gradle").apply {
            writeText("version = findProperty('ortTestVersion') ?: 'not set'\n")
        }

        val result = GradleInspectorFactory.create().resolveDependencies(
            projectDir,
            definitionFile,
            Excludes.EMPTY,
            Includes.EMPTY,
            AnalyzerConfiguration(),
            emptyMap(),
            mapOf("ORG_GRADLE_PROJECT_ortTestVersion" to "1.2.3")
        ).single()

        result.issues should beEmpty()
        result.project.id.version shouldBe "1.2.3"
    }
})
