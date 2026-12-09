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

package org.ossreviewtoolkit.plugins.reporters.freemarker

import io.kotest.core.spec.style.WordSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe

import org.ossreviewtoolkit.model.AnalyzerResult
import org.ossreviewtoolkit.model.AnalyzerRun
import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.OrtResult
import org.ossreviewtoolkit.model.Package
import org.ossreviewtoolkit.model.PackageReference
import org.ossreviewtoolkit.model.Project
import org.ossreviewtoolkit.model.Repository
import org.ossreviewtoolkit.model.Scope
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.ScopeExclude
import org.ossreviewtoolkit.model.config.ScopeExcludeReason
import org.ossreviewtoolkit.reporter.ReporterInput

class PackageModelTest : WordSpec({
    "excluded" should {
        "return the expected value" {
            val id = Identifier("Maven::some-pkg:0.0.1")

            listOf(false, true).forAll { isExcluded ->
                val model = FreemarkerTemplateProcessor.PackageModel(
                    id = id,
                    input = ReporterInput(
                        ortResult = createOrtResult(
                            pkg = Package.EMPTY.copy(id = id),
                            isExcluded = isExcluded
                        )
                    )
                )

                model.excluded shouldBe isExcluded
            }
        }
    }

    "metadataOnly" should {
        "return the expected value" {
            val id = Identifier("Maven::some-pkg:0.0.1")

            listOf(false, true).forAll { isMetadataOnly ->
                val model = FreemarkerTemplateProcessor.PackageModel(
                    id = id,
                    input = ReporterInput(
                        ortResult = createOrtResult(
                            pkg = Package.EMPTY.copy(
                                id = id,
                                isMetadataOnly = isMetadataOnly
                            )
                        )
                    )
                )

                model.metadataOnly shouldBe isMetadataOnly
            }
        }
    }

    "modified" should {
        "return the expected value" {
            val id = Identifier("Maven::some-pkg:0.0.1")

            listOf(false, true).forAll { isModified ->
                val model = FreemarkerTemplateProcessor.PackageModel(
                    id = id,
                    input = ReporterInput(
                        ortResult = createOrtResult(
                            pkg = Package.EMPTY.copy(
                                id = id,
                                isModified = isModified
                            )
                        )
                    )
                )

                model.modified shouldBe isModified
            }
        }
    }
})

private fun createOrtResult(pkg: Package, isExcluded: Boolean = false): OrtResult {
    val scope = Scope(name = "some-scope", dependencies = setOf(PackageReference(pkg.id)))

    return OrtResult.EMPTY.copy(
        repository = Repository.EMPTY.copy(
            config = Repository.EMPTY.config.copy(
                excludes = Excludes(
                    scopes = listOfNotNull(
                        ScopeExclude(
                            pattern = scope.name,
                            reason = ScopeExcludeReason.TEST_DEPENDENCY_OF
                        ).takeIf { isExcluded }
                    )
                )
            )
        ),
        analyzer = AnalyzerRun.EMPTY.copy(
            result = AnalyzerResult.EMPTY.copy(
                projects = setOf(
                    Project.EMPTY.copy(
                        id = Identifier("Maven::some-project:0.0.1"),
                        scopeDependencies = setOf(scope)
                    )
                ),
                packages = setOf(pkg)
            )
        )
    )
}
