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

package org.ossreviewtoolkit.evaluator

import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.OrtResult
import org.ossreviewtoolkit.model.Severity
import org.ossreviewtoolkit.model.licenses.LicenseView
import org.ossreviewtoolkit.utils.common.enumSetOf
import org.ossreviewtoolkit.utils.spdxexpression.SpdxLicenseChoice

/** A [Rule] to check an [OrtResult]. */
open class OrtResultRule(
    ruleSet: RuleSet,
    name: String
) : Rule(ruleSet, name) {
    /** The [OrtResult] to check. */
    val ortResult = ruleSet.ortResult

    override val description = "Evaluating ORT result rule '$name'."

    override fun issueSource() = "$name - ORT result"

    fun issue(severity: Severity, message: String, howToFix: String = ""): Unit =
        issue(
            severity = severity,
            pkgId = null,
            license = null,
            licenseSources = enumSetOf(),
            message = message,
            howToFix = howToFix
        )

    fun hint(message: String, howToFix: String = ""): Unit =
        hint(
            pkgId = null,
            license = null,
            licenseSources = enumSetOf(),
            message = message,
            howToFix = howToFix
        )

    fun warning(message: String, howToFix: String = ""): Unit =
        warning(
            pkgId = null,
            license = null,
            licenseSources = enumSetOf(),
            message = message,
            howToFix = howToFix
        )

    fun error(message: String, howToFix: String = ""): Unit =
        error(
            pkgId = null,
            license = null,
            licenseSources = enumSetOf(),
            message = message,
            howToFix = howToFix
        )

    /**
     * Return the set of packages license choices which are contained in the repository configuration
     * but that do not apply as map keyed by the [Identifier matcher][PackageLicenseChoice.packageId].
     */
    fun getNonApplicablePackageLicenseChoices(licenseView: LicenseView): Map<Identifier, Set<SpdxLicenseChoice>> {
        val packageLicenseChoices = ortResult.repository.config.licenseChoices.packageLicenseChoices
        val choicesByIdMatcher = packageLicenseChoices
            .groupBy({ it.packageId }, { it.licenseChoices })
            .mapValues { (_, choices) -> choices.flatten().toSet() }

        val appliedChoicesByIdMatcher = buildMap<Identifier, MutableSet<SpdxLicenseChoice>> {
            val existingIds = ortResult.getIdentifiers()

            packageLicenseChoices.forEach { packageLicenseChoice ->
                val choices = packageLicenseChoice.licenseChoices

                val matchingIds = existingIds.filterTo(mutableSetOf()) { id ->
                    packageLicenseChoice.isApplicable(id)
                }

                val appliedChoices = matchingIds.flatMapTo(mutableSetOf()) { id ->
                    ruleSet.licenseInfoResolver.resolveLicenseInfo(id).filterExcluded()
                        .effectiveLicenseAndAppliedChoices(licenseView, choices).second.toSet()
                }

                getOrPut(packageLicenseChoice.packageId) { mutableSetOf() } += appliedChoices
            }
        }

        return choicesByIdMatcher.mapValues { (matcher, choices) ->
            choices - appliedChoicesByIdMatcher[matcher].orEmpty()
        }
    }

    /**
     * Return the set of repository license choices which are contained in the repository configuration
     * but that do not apply.
     */
    fun getNonApplicableRepositoryLicenseChoices(licenseView: LicenseView): Set<SpdxLicenseChoice> {
        val repositoryLicenseChoices = ortResult.repository.config.licenseChoices.repositoryLicenseChoices
        val appliedRepositoryLicenseChoices = mutableSetOf<SpdxLicenseChoice>()

        ortResult.getIdentifiers().forEach { id ->
            val appliedChoices = ruleSet.licenseInfoResolver.resolveLicenseInfo(id).filterExcluded()
                .effectiveLicenseAndAppliedChoices(licenseView, repositoryLicenseChoices)
                .second.toSet()

            appliedRepositoryLicenseChoices += appliedChoices
        }

        return repositoryLicenseChoices.toSet() - appliedRepositoryLicenseChoices
    }
}
