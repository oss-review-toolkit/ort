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

package org.ossreviewtoolkit.plugins.advisors.api

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.shouldBe

import java.net.URI

import org.ossreviewtoolkit.model.vulnerabilities.Vulnerability
import org.ossreviewtoolkit.model.vulnerabilities.VulnerabilityReference

class NormalizationTest : WordSpec({
    "normalizeVulnerabilityData()" should {
        "map MODERATE to MEDIUM" {
            reference("CVSS3", "MODERATE").normalize() shouldBe reference("CVSS3", "MEDIUM")
        }

        "map MODERATE to MEDIUM case-insensitively" {
            reference("CVSS3", "Moderate").normalize() shouldBe reference("CVSS3", "MEDIUM")
            reference("cvssv3.1_qr", "moderate").normalize() shouldBe reference("cvssv3.1_qr", "MEDIUM")
        }

        "use upper case for known rating names independently of the scoring system" {
            reference("CVSS:3.1", "Critical", 9.8f).normalize() shouldBe reference("CVSS:3.1", "CRITICAL", 9.8f)
            reference("generic_textual", "Medium").normalize() shouldBe reference("generic_textual", "MEDIUM")
            reference(null, "high").normalize() shouldBe reference(null, "HIGH")
            reference(null, " Low ").normalize() shouldBe reference(null, "LOW")
            reference("CVSS:3.1", "None", 0.0f).normalize() shouldBe reference("CVSS:3.1", "NONE", 0.0f)
        }

        "calculate a missing score from the vector" {
            reference("CVSS_V3", "HIGH", vector = CVSS3_VECTOR_7_5).normalize() shouldBe
                reference("CVSS_V3", "HIGH", 7.5f, CVSS3_VECTOR_7_5)
        }

        "calculate the score from all metrics of the vector" {
            reference("CVSS_V4", null, vector = CVSS4_VECTOR_8_5).normalize() shouldBe
                reference("CVSS_V4", "HIGH", 8.5f, CVSS4_VECTOR_8_5)
            reference("CVSS_V4", null, vector = CVSS4_VECTOR_5_9).normalize() shouldBe
                reference("CVSS_V4", "MEDIUM", 5.9f, CVSS4_VECTOR_5_9)
        }

        "derive a missing severity from the score" {
            reference("CVSS_V3", null, 9.8f).normalize() shouldBe reference("CVSS_V3", "CRITICAL", 9.8f)
        }

        "derive a missing severity from the score calculated from the vector" {
            reference("CVSS_V3", null, vector = CVSS3_VECTOR_7_5).normalize() shouldBe
                reference("CVSS_V3", "HIGH", 7.5f, CVSS3_VECTOR_7_5)
        }

        "derive the severity from the score if it is no rating of the scoring system" {
            reference("CVSS:3.1", "Important", 7.5f).normalize() shouldBe reference("CVSS:3.1", "HIGH", 7.5f)
            reference("CVSS2", "CRITICAL", 9.3f).normalize() shouldBe reference("CVSS2", "HIGH", 9.3f)
            reference("CVSS2", "NONE", 5.0f).normalize() shouldBe reference("CVSS2", "MEDIUM", 5.0f)
        }

        "derive the severity from the vector if it is no rating of the scoring system" {
            reference("CVSS_V3", "Important", vector = CVSS3_VECTOR_7_5).normalize() shouldBe
                reference("CVSS_V3", "HIGH", 7.5f, CVSS3_VECTOR_7_5)
        }

        "keep a severity that is no rating if the scoring system is unknown" {
            reference("rhas", "Important", 7.5f).normalize() shouldBe reference("rhas", "Important", 7.5f)
        }

        "keep a rating that does not match the score" {
            reference("CVSS3", "HIGH", 5.0f).normalize() shouldBe reference("CVSS3", "HIGH", 5.0f)
        }

        "keep the severity if no rating can be derived" {
            reference("rhas", "Important").normalize() shouldBe reference("rhas", "Important")
        }
    }
})

private const val CVSS3_VECTOR_7_5 = "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:H"

private const val CVSS4_VECTOR_8_5 = "CVSS:4.0/AV:L/AC:L/AT:N/PR:L/UI:N/VC:H/VI:H/VA:H/SC:N/SI:N/SA:N"

/** The same vector with an exploit maturity of "unreported", which lowers the score. */
private const val CVSS4_VECTOR_5_9 = "$CVSS4_VECTOR_8_5/E:U"

private fun reference(scoringSystem: String?, severity: String?, score: Float? = null, vector: String? = null) =
    VulnerabilityReference(URI("https://example.org"), scoringSystem, severity, score, vector)

private fun VulnerabilityReference.normalize(): VulnerabilityReference =
    listOf(Vulnerability(id = "CVE-0000-0000", references = listOf(this)))
        .normalizeVulnerabilityData()
        .single()
        .references
        .single()
