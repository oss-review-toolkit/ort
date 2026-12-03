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

package org.ossreviewtoolkit.plugins.advisors.osv

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.should

import java.net.URI
import java.time.Instant

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

import org.ossreviewtoolkit.clients.osv.Reference
import org.ossreviewtoolkit.clients.osv.Severity
import org.ossreviewtoolkit.clients.osv.Vulnerability
import org.ossreviewtoolkit.model.vulnerabilities.VulnerabilityReference
import org.ossreviewtoolkit.plugins.advisors.api.normalizeVulnerabilityData

class OsvTest : WordSpec({
    "The normalized references of a vulnerability" should {
        "have the database-specific severity if there is no OSV severity" {
            val vulnerability = osvVulnerability(databaseSeverity = "MODERATE")

            vulnerability.toNormalizedReferences() should containExactly(
                VulnerabilityReference(URI(URL), scoringSystem = null, severity = "MEDIUM", score = null, vector = null)
            )
        }

        "have the severity for each CVSS vector" {
            val vulnerability = osvVulnerability(
                Severity(Severity.Type.CVSS_V3, CVSS3_VECTOR),
                Severity(Severity.Type.CVSS_V4, CVSS4_VECTOR),
                databaseSeverity = "HIGH"
            )

            vulnerability.toNormalizedReferences() should containExactly(
                VulnerabilityReference(URI(URL), "CVSS_V3", severity = "MEDIUM", score = 5.3f, vector = CVSS3_VECTOR),
                VulnerabilityReference(URI(URL), "CVSS_V4", severity = "HIGH", score = 8.7f, vector = CVSS4_VECTOR)
            )
        }

        "have the severity for the Ubuntu priority" {
            val vulnerability = osvVulnerability(Severity(Severity.Type.UBUNTU, "medium"))

            vulnerability.toNormalizedReferences() should containExactly(
                VulnerabilityReference(URI(URL), "UBUNTU", severity = null, score = null, vector = "medium")
            )
        }
    }
})

private const val PURL = "pkg:npm/example@1.0.0"
private const val URL = "https://example.org/advisory"

/** A vector with the score 5.3, which is rated as "MEDIUM". */
private const val CVSS3_VECTOR = "CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L"

/** A vector with the score 8.7, which is rated as "HIGH". */
private const val CVSS4_VECTOR = "CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:N/VI:N/VA:H/SC:N/SI:N/SA:N"

private fun osvVulnerability(vararg severity: Severity, databaseSeverity: String? = null) =
    Vulnerability(
        id = "GHSA-0000-0000-0000",
        modified = Instant.EPOCH,
        severity = severity.toSet(),
        references = setOf(Reference(Reference.Type.ADVISORY, URL)),
        databaseSpecific = databaseSeverity?.let { buildJsonObject { put("severity", JsonPrimitive(it)) } }
    )

/** Return the references as they are contained in the result of the advisor, which normalizes the vulnerabilities. */
private fun Vulnerability.toNormalizedReferences(): List<VulnerabilityReference> =
    listOf(toOrtVulnerability(PURL)).normalizeVulnerabilityData().single().references
