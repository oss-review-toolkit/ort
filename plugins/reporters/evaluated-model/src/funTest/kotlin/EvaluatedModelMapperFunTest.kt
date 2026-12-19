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
import io.kotest.matchers.shouldBe

import org.ossreviewtoolkit.model.CopyrightFinding
import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.LicenseFinding
import org.ossreviewtoolkit.model.OrtResult
import org.ossreviewtoolkit.model.RepositoryProvenance
import org.ossreviewtoolkit.model.TextLocation
import org.ossreviewtoolkit.model.config.CopyrightGarbage
import org.ossreviewtoolkit.model.config.LicenseFindingCuration
import org.ossreviewtoolkit.model.config.LicenseFindingCurationReason
import org.ossreviewtoolkit.reporter.ReporterInput
import org.ossreviewtoolkit.utils.spdxexpression.toSpdx
import org.ossreviewtoolkit.utils.test.readOrtResult

/** The project which is located in the nested repository "sub/module". */
private val NESTED_PROJECT_ID = Identifier("Gradle:org.ossreviewtoolkit:nested-fake-project:1.0.0")
private const val NESTED_PROJECT_URL = "https://example.com/git"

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

    "The copyright findings" should {
        "contain a copyright finding only once if it is matched to findings of different licenses" {
            val licenseFindings = setOf(
                LicenseFinding("MIT", TextLocation("project/file.c", 1, 5)),
                LicenseFinding("Apache-2.0", TextLocation("project/file.c", 8, 12))
            )
            val copyrightFindings = setOf(
                CopyrightFinding("Copyright (c) example authors.", TextLocation("project/file.c", 6))
            )

            val findings = ortResult.replaceFindings(NESTED_PROJECT_URL, licenseFindings, copyrightFindings)
                .getEvaluatedFindings(NESTED_PROJECT_ID)

            // Do not use collection matchers for the findings, because they have cyclic references.
            findings.count { it.type == EvaluatedFindingType.LICENSE } shouldBe 2
            findings.count { it.type == EvaluatedFindingType.COPYRIGHT } shouldBe 1
        }

        "contain copyright garbage flagged as garbage" {
            val licenseFindings = setOf(LicenseFinding("MIT", TextLocation("project/file.c", 1, 5)))
            val copyrightFindings = setOf(
                CopyrightFinding("Copyright (c) example authors.", TextLocation("project/file.c", 1)),
                CopyrightFinding("Copyright (c) garbage", TextLocation("project/file.c", 2))
            )

            val findings = ortResult.replaceFindings(NESTED_PROJECT_URL, licenseFindings, copyrightFindings)
                .getEvaluatedFindings(NESTED_PROJECT_ID, copyrightGarbage = setOf("Copyright (c) garbage"))

            findings.mapNotNull { finding -> finding.copyright?.let { it.statement to finding.isGarbage } } should
                containExactly("Copyright (c) example authors." to false, "Copyright (c) garbage" to true)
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

/** Replace the findings of all scan results for the repository with the given [vcsUrl]. */
private fun OrtResult.replaceFindings(
    vcsUrl: String,
    licenseFindings: Set<LicenseFinding>,
    copyrightFindings: Set<CopyrightFinding>
): OrtResult {
    val scannerRun = checkNotNull(scanner)

    val scanResults = scannerRun.scanResults.mapTo(mutableSetOf()) { scanResult ->
        if ((scanResult.provenance as? RepositoryProvenance)?.vcsInfo?.url == vcsUrl) {
            val summary = scanResult.summary.copy(
                licenseFindings = licenseFindings,
                copyrightFindings = copyrightFindings
            )

            scanResult.copy(summary = summary)
        } else {
            scanResult
        }
    }

    return copy(scanner = scannerRun.copy(scanResults = scanResults))
}

private fun OrtResult.getEvaluatedFindings(
    id: Identifier,
    copyrightGarbage: Set<String> = emptySet()
): List<EvaluatedFinding> {
    val input = ReporterInput(this, copyrightGarbage = CopyrightGarbage(copyrightGarbage))

    return EvaluatedModelMapper(input).build().packages.single { it.id == id }.findings
}
