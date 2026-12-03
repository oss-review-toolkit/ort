/*
 * Copyright (C) 2020 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

import org.metaeffekt.core.security.cvss.CvssVector

import org.ossreviewtoolkit.model.AdvisorResult
import org.ossreviewtoolkit.model.vulnerabilities.Vulnerability
import org.ossreviewtoolkit.model.vulnerabilities.VulnerabilityReference

fun AdvisorResult.normalizeVulnerabilityData(): AdvisorResult =
    copy(vulnerabilities = vulnerabilities.normalizeVulnerabilityData())

fun List<Vulnerability>.normalizeVulnerabilityData(): List<Vulnerability> =
    map { vulnerability ->
        val normalizedReferences = vulnerability.references.map { reference ->
            reference
                .run {
                    // Use the normalized name for known ratings, e.g. "MEDIUM" for "Medium" or "MODERATE",
                    // independently of the scoring system. Leave other severities, like vendor-specific ratings,
                    // unchanged.
                    VulnerabilityReference.normalizeRatingName(severity)?.let { copy(severity = it) } ?: this
                }
                .run {
                    // Reconstruct the score from the vector if possible. Use the overall score, as it takes all metrics
                    // of the vector into account, like the exploit maturity in CVSS version 4. For vectors that only
                    // contain base metrics, it is the base score.
                    if (score == null && vector != null) {
                        val score = CvssVector.parseVector(vector)?.overallScore?.toFloat()
                        copy(score = score)
                    } else {
                        this
                    }
                }
                .run {
                    // Reconstruct the severity from the scoring system and score if it is missing or is no rating of
                    // the scoring system, like "CRITICAL" for CVSS version 2 or a vendor-specific rating. Keep ratings
                    // of the scoring system even if they do not match the score, as they were assigned by the source.
                    val validRating = VulnerabilityReference.parseQualitativeRating(scoringSystem, severity)
                    val derivedRating = VulnerabilityReference.getQualitativeRating(scoringSystem, score)

                    if (validRating == null && derivedRating != null) copy(severity = derivedRating.name) else this
                }
        }

        vulnerability.copy(references = normalizedReferences)
    }
