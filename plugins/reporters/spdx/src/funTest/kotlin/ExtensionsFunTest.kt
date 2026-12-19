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

package org.ossreviewtoolkit.plugins.reporters.spdx

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.should

import java.util.concurrent.atomic.AtomicInteger

import org.ossreviewtoolkit.model.AnalyzerResult
import org.ossreviewtoolkit.model.AnalyzerRun
import org.ossreviewtoolkit.model.CopyrightFinding
import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.LicenseFinding
import org.ossreviewtoolkit.model.OrtResult
import org.ossreviewtoolkit.model.Project
import org.ossreviewtoolkit.model.Repository
import org.ossreviewtoolkit.model.RepositoryProvenance
import org.ossreviewtoolkit.model.ScanResult
import org.ossreviewtoolkit.model.ScanSummary
import org.ossreviewtoolkit.model.ScannerDetails
import org.ossreviewtoolkit.model.SourceCodeOrigin
import org.ossreviewtoolkit.model.TextLocation
import org.ossreviewtoolkit.model.VcsInfo
import org.ossreviewtoolkit.model.VcsType
import org.ossreviewtoolkit.model.config.Curations
import org.ossreviewtoolkit.model.config.LicenseFindingCuration
import org.ossreviewtoolkit.model.config.LicenseFindingCurationReason
import org.ossreviewtoolkit.model.config.RepositoryConfiguration
import org.ossreviewtoolkit.reporter.ReporterInput
import org.ossreviewtoolkit.utils.spdxexpression.toSpdx
import org.ossreviewtoolkit.utils.test.scannerRunOf

class ExtensionsFunTest : WordSpec({
    "getSpdxFiles()" should {
        "apply license finding curations to the files of a project in a nested repository" {
            val rootVcs = VcsInfo(VcsType.GIT, "https://example.com/root.git", "main")
            val nestedVcs = rootVcs.copy(url = "https://example.com/nested.git")
            val projectId = Identifier("Maven:group:nested-project:1.0")

            // The paths of license finding curations are relative to the root repository, while the paths of the
            // findings and of the file list are relative to the nested repository.
            val curation = LicenseFindingCuration(
                path = "sub/module/src/file.c",
                detectedLicense = "MIT".toSpdx(),
                concludedLicense = "Apache-2.0".toSpdx(),
                reason = LicenseFindingCurationReason.INCORRECT
            )

            val ortResult = OrtResult(
                repository = Repository(
                    vcs = rootVcs,
                    nestedRepositories = mapOf("sub/module" to nestedVcs),
                    config = RepositoryConfiguration(curations = Curations(licenseFindings = listOf(curation)))
                ),
                analyzer = AnalyzerRun.EMPTY.copy(
                    result = AnalyzerResult.EMPTY.copy(
                        projects = setOf(
                            Project.EMPTY.copy(
                                id = projectId,
                                definitionFilePath = "pom.xml",
                                vcsProcessed = nestedVcs
                            )
                        )
                    )
                ),
                scanner = scannerRunOf(
                    projectId to listOf(
                        ScanResult(
                            provenance = RepositoryProvenance(nestedVcs, nestedVcs.revision),
                            scanner = ScannerDetails.EMPTY.copy(name = "scanner"),
                            summary = ScanSummary.EMPTY.copy(
                                licenseFindings = setOf(LicenseFinding("MIT", TextLocation("src/file.c", 1, 5))),
                                copyrightFindings = setOf(
                                    CopyrightFinding("Copyright (C) 2026 Holder", TextLocation("src/file.c", 1))
                                )
                            )
                        )
                    )
                )
            )

            val files = ortResult.getSpdxFiles(
                id = projectId,
                licenseInfoResolver = ReporterInput(ortResult).licenseInfoResolver,
                sourceCodeOrigin = SourceCodeOrigin.VCS,
                nextFileIndex = AtomicInteger(1)
            )

            files.map { Triple(it.filename, it.licenseInfoInFiles, it.copyrightText) } should containExactly(
                Triple("src/file.c", listOf("Apache-2.0"), "Copyright (C) 2026 Holder")
            )
        }
    }
})
