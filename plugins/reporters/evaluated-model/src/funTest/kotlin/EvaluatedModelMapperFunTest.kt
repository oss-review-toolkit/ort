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

package org.ossreviewtoolkit.plugins.reporters.evaluatedmodel

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.should

import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.OrtResult
import org.ossreviewtoolkit.model.config.LicenseFindingCuration
import org.ossreviewtoolkit.model.config.LicenseFindingCurationReason
import org.ossreviewtoolkit.reporter.ReporterInput
import org.ossreviewtoolkit.utils.spdxexpression.toSpdx
import org.ossreviewtoolkit.utils.test.readOrtResult

/** The project which is located in the nested repository "sub/module". */
private val NESTED_PROJECT_ID = Identifier("Gradle:org.ossreviewtoolkit:nested-fake-project:1.0.0")

class EvaluatedModelMapperFunTest : WordSpec({
    val ortResult by lazy { readOrtResult("/reporter-test-input.yml") }

    "The findings of a project in a nested repository" should {
        "have the license finding curations applied" {
            val curation = LicenseFindingCuration(
                path = "sub/module/project/file.kt",
                detectedLicense = "Apache-2.0".toSpdx(),
                concludedLicense = "BSD-3-Clause".toSpdx(),
                reason = LicenseFindingCurationReason.INCORRECT
            )

            val findings = ortResult.addLicenseFindingCurations(curation).getEvaluatedFindings(NESTED_PROJECT_ID)

            findings.filter { it.path == "project/file.kt" }.map { it.license?.id } should
                containExactly("BSD-3-Clause")
        }
    }
})

private fun OrtResult.addLicenseFindingCurations(vararg curations: LicenseFindingCuration): OrtResult {
    val config = repository.config
    val licenseFindingCurations = config.curations.licenseFindings + curations

    return copy(
        repository = repository.copy(
            config = config.copy(curations = config.curations.copy(licenseFindings = licenseFindingCurations))
        )
    )
}

private fun OrtResult.getEvaluatedFindings(id: Identifier): List<EvaluatedFinding> =
    EvaluatedModelMapper(ReporterInput(this)).build().packages.single { it.id == id }.findings
