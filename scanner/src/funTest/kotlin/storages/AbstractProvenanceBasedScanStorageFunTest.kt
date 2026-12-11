/*
 * Copyright (C) 2021 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.scanner.storages

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.listeners.TestListener
import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.collections.containExactlyInAnyOrder
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import org.ossreviewtoolkit.model.ArtifactProvenance
import org.ossreviewtoolkit.model.Hash
import org.ossreviewtoolkit.model.HashAlgorithm
import org.ossreviewtoolkit.model.KnownProvenance
import org.ossreviewtoolkit.model.LicenseFinding
import org.ossreviewtoolkit.model.Provenance
import org.ossreviewtoolkit.model.RemoteArtifact
import org.ossreviewtoolkit.model.RepositoryProvenance
import org.ossreviewtoolkit.model.ScanResult
import org.ossreviewtoolkit.model.ScanSummary
import org.ossreviewtoolkit.model.ScannerDetails
import org.ossreviewtoolkit.model.TextLocation
import org.ossreviewtoolkit.model.UnknownProvenance
import org.ossreviewtoolkit.model.VcsInfo
import org.ossreviewtoolkit.model.VcsType
import org.ossreviewtoolkit.scanner.ProvenanceBasedScanStorage
import org.ossreviewtoolkit.scanner.ScanStorageException
import org.ossreviewtoolkit.scanner.ScannerMatcher

abstract class AbstractProvenanceBasedScanStorageFunTest(vararg listeners: TestListener) : WordSpec() {
    private lateinit var storage: ProvenanceBasedScanStorage

    protected abstract fun createStorage(): ProvenanceBasedScanStorage

    init {
        extensions(listeners.asList())

        beforeEach {
            storage = createStorage()
        }

        "Adding a scan result" should {
            "succeed for a valid scan result" {
                val scanResult = createScanResult()

                val writeResult = storage.write(scanResult)
                val readResult = storage.read(scanResult.provenance as KnownProvenance)

                writeResult shouldBe true
                readResult should containExactly(scanResult)
            }

            "return false if a result for the same provenance and scanner is already stored" {
                val scanResult = createScanResult()
                storage.write(scanResult)

                val writeResult = storage.write(scanResult)

                writeResult shouldBe false
            }

            "fail if provenance information is missing" {
                val scanResult = createScanResult(provenance = UnknownProvenance)

                shouldThrow<ScanStorageException> { storage.write(scanResult) }
            }

            "fail if the provenance contains a VCS path" {
                val scanResult = createScanResult(
                    provenance = createRepositoryProvenance(
                        vcsInfo = VcsInfo.valid().copy(path = "path")
                    )
                )

                shouldThrow<ScanStorageException> { storage.write(scanResult) }
            }

            "ignore the VCS revision in favor of the resolved revision when adding a duplicate" {
                val scanResult1 = createScanResult(provenance = createRepositoryProvenance())
                val scanResult2 = createScanResult(
                    provenance = createRepositoryProvenance(
                        vcsInfo = VcsInfo.valid().copy(revision = "another")
                    )
                )
                storage.write(scanResult1)

                val writeResult = storage.write(scanResult2)

                writeResult shouldBe false
            }
        }

        "Deleting scan results" should {
            "remove repository results using the resolved revision" {
                val provenance = createRepositoryProvenance()
                val otherProvenance = createRepositoryProvenance(resolvedRevision = "another-resolved-revision")
                val scanResult1 = createScanResult(provenance = provenance)
                val scanResult2 = createScanResult(
                    provenance = provenance,
                    scannerDetails = createScannerDetails(name = "other")
                )
                val otherScanResult = createScanResult(provenance = otherProvenance)
                val requestedProvenance = provenance.copy(vcsInfo = provenance.vcsInfo.copy(revision = "another"))

                storage.write(scanResult1)
                storage.write(scanResult2)
                storage.write(otherScanResult)

                storage.delete(requestedProvenance) shouldBe true
                storage.read(provenance) shouldBe emptyList()
                storage.read(otherProvenance) should containExactly(otherScanResult)
            }

            "remove all results for a provenance" {
                val scanResult1 = createScanResult()
                val scanResult2 = createScanResult(scannerDetails = createScannerDetails(name = "other"))
                val otherScanResult = createScanResult(provenance = createRepositoryProvenance())
                val provenance = scanResult1.provenance as KnownProvenance

                storage.write(scanResult1)
                storage.write(scanResult2)
                storage.write(otherScanResult)

                storage.delete(provenance) shouldBe true
                storage.read(provenance) shouldBe emptyList()
                storage.read(otherScanResult.provenance as KnownProvenance) should containExactly(otherScanResult)
            }

            "remove only the results of matching scanners" {
                val scanResult1 = createScanResult(scannerDetails = createScannerDetails(configuration = "config1"))
                val scanResult2 = createScanResult(scannerDetails = createScannerDetails(configuration = "config2"))
                val scanResult3 = createScanResult(scannerDetails = createScannerDetails(name = "other"))
                val provenance = scanResult1.provenance as KnownProvenance
                val matcher = ScannerMatcher.create(scanResult1.scanner).copy(configuration = null)

                storage.write(scanResult1)
                storage.write(scanResult2)
                storage.write(scanResult3)

                storage.delete(provenance, matcher) shouldBe true
                storage.read(provenance) should containExactly(scanResult3)
            }

            "remove all results for a provenance if all scanners match" {
                val scanResult = createScanResult()
                val provenance = scanResult.provenance as KnownProvenance

                storage.write(scanResult)

                storage.delete(provenance, ScannerMatcher.create(scanResult.scanner)) shouldBe true
                storage.read(provenance) shouldBe emptyList()
            }

            "return false if no results are stored for the provenance" {
                storage.delete(createScanResult().provenance as KnownProvenance) shouldBe false
            }

            "return false if no stored results match the scanner" {
                val scanResult = createScanResult()
                val provenance = scanResult.provenance as KnownProvenance
                val matcher = ScannerMatcher.create(createScannerDetails(name = "other"))

                storage.write(scanResult)

                storage.delete(provenance, matcher) shouldBe false
                storage.read(provenance) should containExactly(scanResult)
            }

            "fail if the provenance contains a VCS path" {
                val provenance = createRepositoryProvenance(vcsInfo = VcsInfo.valid().copy(path = "path"))

                shouldThrow<ScanStorageException> { storage.delete(provenance) }
            }
        }

        "Reading a scan result" should {
            "find all scan results for a provenance" {
                val scanResult1 = createScanResult()
                val scanResult2 = createScanResult(scannerDetails = createScannerDetails(name = "other"))

                storage.write(scanResult1)
                storage.write(scanResult2)

                val readResult = storage.read(scanResult1.provenance as KnownProvenance)

                readResult should containExactlyInAnyOrder(scanResult1, scanResult2)
            }

            "use only the resolved revision for matching and return the provided provenance" {
                val provenance1 = createRepositoryProvenance()
                val provenance2 = provenance1.copy(vcsInfo = provenance1.vcsInfo.copy(revision = "another"))

                val scanResult = createScanResult(provenance = provenance1)

                storage.write(scanResult)

                val readResult = storage.read(provenance2)

                readResult should containExactly(scanResult.copy(provenance = provenance2))
            }

            "fail if the provenance contains a VCS path" {
                val provenance = createRepositoryProvenance(vcsInfo = VcsInfo.valid().copy(path = "path"))
                val matcher = ScannerMatcher.create(createScannerDetails())

                shouldThrow<ScanStorageException> { storage.read(provenance) }
                shouldThrow<ScanStorageException> { storage.read(provenance, matcher) }
            }

            "find scan result for a specific scanner" {
                val scanResult1 = createScanResult()
                val scanResult2 = createScanResult(scannerDetails = createScannerDetails(name = "other"))

                storage.write(scanResult1)
                storage.write(scanResult2)

                val readResult = storage.read(
                    scanResult1.provenance as KnownProvenance,
                    ScannerMatcher.create(scanResult1.scanner)
                )

                readResult should containExactly(scanResult1)
            }

            "find all scan results for scanners with names matching a pattern" {
                val scanResult1 = createScanResult(scannerDetails = createScannerDetails(name = "name1"))
                val scanResult2 = createScanResult(scannerDetails = createScannerDetails(name = "name2"))
                val scanResult3 = createScanResult(scannerDetails = createScannerDetails(name = "other name"))
                val matcher = ScannerMatcher.create(scanResult1.scanner).copy(regScannerName = "name.+")

                storage.write(scanResult1)
                storage.write(scanResult2)
                storage.write(scanResult3)

                val readResult = storage.read(scanResult1.provenance as KnownProvenance, matcher)

                readResult should containExactlyInAnyOrder(scanResult1, scanResult2)
            }

            "find all scan results for compatible scanners" {
                val scanResult = createScanResult()
                val scanResultCompatible1 = createScanResult(scannerDetails = createScannerDetails(version = "1.0.1"))
                val scanResultCompatible2 =
                    createScanResult(scannerDetails = createScannerDetails(version = "1.0.1-alpha.1"))
                val scanResultIncompatible = createScanResult(scannerDetails = createScannerDetails(version = "2.0.0"))
                val matcher = ScannerMatcher.create(scanResult.scanner)

                storage.write(scanResult)
                storage.write(scanResultCompatible1)
                storage.write(scanResultCompatible2)
                storage.write(scanResultIncompatible)

                val readResult = storage.read(scanResult.provenance as KnownProvenance, matcher)

                readResult should containExactlyInAnyOrder(scanResult, scanResultCompatible1, scanResultCompatible2)
            }
        }
    }
}

private fun RemoteArtifact.Companion.valid() =
    RemoteArtifact(
        url = "https://repo1.maven.org/maven2/org/apache/logging/log4j/log4j-api/2.14.1/log4j-api-2.14.1-sources.jar",
        hash = Hash("b2327c47ca413c1ec183575b19598e281fcd74d8", HashAlgorithm.SHA1)
    )

private fun VcsInfo.Companion.valid() =
    VcsInfo(
        type = VcsType.GIT,
        url = "https://github.com/oss-review-toolkit/ort.git",
        revision = "f42e41a8fedc1e0acd78fab147e91fa047cb2853"
    )

private fun createKnownProvenance() = ArtifactProvenance(sourceArtifact = RemoteArtifact.valid())

private fun createRepositoryProvenance(
    vcsInfo: VcsInfo = VcsInfo.valid(),
    resolvedRevision: String = VcsInfo.valid().revision
) = RepositoryProvenance(vcsInfo, resolvedRevision)

private fun createScannerDetails(
    name: String = "name",
    version: String = "1.0.0",
    configuration: String = "configuration"
) = ScannerDetails(name, version, configuration)

private fun createScanResult(
    provenance: Provenance = createKnownProvenance(),
    scannerDetails: ScannerDetails = createScannerDetails(),
    license: String = "Apache-2.0"
) = ScanResult(
    provenance,
    scannerDetails,
    ScanSummary.EMPTY.copy(
        licenseFindings = setOf(
            LicenseFinding(license, TextLocation("file.txt", 1, 2))
        )
    )
)
