/*
 * Copyright (C) 2022 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.plugins.advisors.osv

import io.kotest.core.spec.style.WordSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.shouldBeSingleton
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.maps.shouldMatchAll
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNot
import io.kotest.matchers.string.shouldContain

import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.Package
import org.ossreviewtoolkit.model.VcsInfo
import org.ossreviewtoolkit.model.vulnerabilities.Vulnerability
import org.ossreviewtoolkit.plugins.advisors.api.normalizeVulnerabilityData
import org.ossreviewtoolkit.utils.test.identifierToPackage
import org.ossreviewtoolkit.utils.test.readResourceValue

class OsvFunTest : WordSpec({
    "retrievePackageFindings()" should {
        "return the vulnerabilities for the supported ecosystems" {
            val osv = OsvFactory.create()

            // Do not set a PURL here!
            val invalidPackage = Package.EMPTY.copy(id = Identifier("An:invalid:package:1.2.3"))

            val packages = setOf(
                "Crate::sys-info:0.7.0",
                "Composer:thorsten:phpmyfaq:3.0.7",
                "Gem::rack:2.0.4",
                "Go::github.com/nats-io/nats-server/v2:2.1.0",
                "Hackage::xml-conduit:0.5.0",
                "Maven:com.jfinal:jfinal:1.4",
                "NPM::rebber:1.0.0",
                "NuGet::Bunkum:4.0.0",
                "Pub::http:0.13.1",
                "PyPI::django:3.2",
                "Swift::github.com/apple/swift-nio:2.41.0"
            ).mapTo(mutableSetOf(invalidPackage)) { identifierToPackage(it) }

            val packageFindings = osv.retrievePackageFindings(packages)

            packageFindings.keys shouldContainExactlyInAnyOrder packages

            (packageFindings - invalidPackage).values.forAll { result ->
                result.vulnerabilities shouldNot beEmpty()
                result.summary.issues should beEmpty()
            }

            packageFindings.shouldMatchAll(
                invalidPackage to { result ->
                    result.vulnerabilities should beEmpty()
                    result.summary.issues shouldBeSingleton {
                        it.message shouldContain "package 'An:invalid:package:1.2.3' failed"
                        it.message shouldContain "invalid ecosystem"
                    }
                }
            )
        }

        "return the expected result for the given package(s)" {
            val osv = OsvFactory.create()

            // The following packages have been chosen because they have only one vulnerability with the oldest possible
            // modified date from the current OSV database, in order to hopefully minimize the flakiness.
            val packages = setOf(
                // Package with severity:
                "NPM::find-my-way:3.0.0",
                // Package with severities for different CVSS versions, which are rated differently:
                "Gem::request_store:1.3.2",
                // Package without severity, but with severity inside the databaseSpecific JSON object:
                "NPM::discord-markdown:2.3.0",
                // Package without severity:
                "PyPI::donfig:0.2.0"
            ).mapTo(mutableSetOf()) {
                identifierToPackage(it)
            }

            val packageFindings = osv.retrievePackageFindings(packages).entries.associate {
                it.key.id to it.value.vulnerabilities.normalizeVulnerabilityData()
            }

            val expectedResult = readResourceValue<Map<Identifier, List<Vulnerability>>>(
                "/retrieve-package-findings-expected-result.yml"
            )

            packageFindings shouldBe expectedResult
        }

        // TODO: Enable this again once https://github.com/google/osv.dev/issues/5618 is fixed.
        "return the vulnerabilities for the commit of Hadoop 3.3.1".config(enabled = false) {
            val osv = OsvFactory.create()
            val pkg = Package.EMPTY.copy(
                vcsProcessed = VcsInfo.EMPTY.copy(revision = "a3b9c37a397ad4188041dd80621bdeefc46885f2")
            )

            val packageFindings = osv.retrievePackageFindings(setOf(pkg)).entries.associate {
                it.key.id to it.value.vulnerabilities
            }

            val expectedResult = readResourceValue<Map<Identifier, List<Vulnerability>>>(
                "/hadoop-commit-has-expected-result.yml"
            )

            packageFindings shouldBe expectedResult
        }

        "return a superset of the expected vulnerability ids for github purls" {
            val osv = OsvFactory.create()
            val purls = listOf(
                // By SHA-1:
                "pkg:github/madler/zlib@cacf7f1d4e3d44d871b605da3b647f07d718623f",
                // By Git Tag:
                "pkg:github/madler/zlib@v1.2.11",
                // By semantic version. This is an invalid purl as version should be git tag or commit, but works too.
                "pkg:github/madler/zlib@1.2.11"
            )

            val packages = purls.mapIndexedTo(mutableSetOf()) { index, purl ->
                Package.EMPTY.copy(id = Identifier("Unmanaged::pkg-$index:1.0.0"), purl = purl)
            }

            val packageFindings = osv.retrievePackageFindings(packages).entries.associate {
                it.key.id.toCoordinates() to it.value.vulnerabilities
            }

            val expectedResult = readResourceValue<Map<Identifier, List<Vulnerability>>>(
                "/github-purls-expected-result.yml"
            ).mapKeys { it.key.toCoordinates() }

            packageFindings.keys shouldContainExactlyInAnyOrder expectedResult.keys
            packageFindings.keys.forAll { id ->
                packageFindings.getValue(id).map { it.id } shouldContainAll
                    expectedResult.getValue(id).map { it.id }
            }
        }

        "associate vulnerabilities correctly for packages with duplicate requests" {
            val osv = OsvFactory.create()
            val purl = "pkg:npm/find-my-way@3.0.0"
            val packages = setOf(
                Package.EMPTY.copy(id = Identifier("NPM::find-my-way:3.0.0"), purl = purl),
                Package.EMPTY.copy(id = Identifier("NPM::find-my-way-vendored:3.0.0"), purl = purl),
                identifierToPackage("PyPI::donfig:0.2.0")
            )

            val packageFindings = osv.retrievePackageFindings(packages)

            packageFindings shouldHaveSize 3
        }
    }
})
