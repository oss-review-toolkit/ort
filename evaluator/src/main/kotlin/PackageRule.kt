/*
 * Copyright (C) 2017 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

import java.util.EnumSet

import org.ossreviewtoolkit.model.CuratedPackage
import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.LicenseSource
import org.ossreviewtoolkit.model.Package
import org.ossreviewtoolkit.model.Project
import org.ossreviewtoolkit.model.Severity
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.licenses.LicenseView
import org.ossreviewtoolkit.model.licenses.ResolvedLicense
import org.ossreviewtoolkit.model.licenses.ResolvedLicenseInfo
import org.ossreviewtoolkit.model.vulnerabilities.Cvss2Rating
import org.ossreviewtoolkit.model.vulnerabilities.Cvss3Rating
import org.ossreviewtoolkit.model.vulnerabilities.Cvss4Rating
import org.ossreviewtoolkit.model.vulnerabilities.Vulnerability
import org.ossreviewtoolkit.model.vulnerabilities.VulnerabilityReference
import org.ossreviewtoolkit.utils.common.enumSetOf
import org.ossreviewtoolkit.utils.spdx.SpdxConstants
import org.ossreviewtoolkit.utils.spdxexpression.SpdxExpression
import org.ossreviewtoolkit.utils.spdxexpression.SpdxLicenseReferenceExpression

/** A [Rule] to check a single [Package]. */
@Suppress("TooManyFunctions")
open class PackageRule(
    ruleSet: RuleSet,
    name: String,

    /** The [CuratedPackage] to check. */
    val pkg: CuratedPackage,

    /** The resolved license info for the [Package]. */
    val resolvedLicenseInfo: ResolvedLicenseInfo
) : Rule(ruleSet, name) {
    private val licenseRules = mutableListOf<LicenseRule>()
    private val effectiveLicenseForLicenseView = mutableMapOf<LicenseView, SpdxExpression?>()

    @Suppress("unused") // This is intended to be used by rule implementations.
    val uncuratedPkg: Package by lazy {
        @Suppress("UnsafeCallOnNullableType")
        ruleSet.ortResult.getUncuratedPackageOrProject(pkg.metadata.id)!!
    }

    override val description = "Evaluating rule '$name' for package '${pkg.metadata.id.toCoordinates()}'."

    override fun issueSource() = "$name - ${pkg.metadata.id.toCoordinates()}"

    override fun runInternal() {
        licenseRules.forEach { it.evaluate() }
    }

    /** Return the effective license of [pkg] for the given [licenseView]. */
    fun getEffectiveLicense(licenseView: LicenseView): SpdxExpression? =
        effectiveLicenseForLicenseView.getOrPut(licenseView) {
            resolvedLicenseInfo.filterExcluded().effectiveLicense(
                licenseView,
                ruleSet.ortResult.getPackageLicenseChoices(pkg.metadata.id),
                ruleSet.ortResult.getRepositoryLicenseChoices()
            )?.sorted()
        }

    /** A [RuleMatcher] that checks whether any vulnerability was found for the [package][pkg]. */
    fun hasVulnerability(): RuleMatcher {
        return object : RuleMatcher {
            override val description = "hasVulnerability()"

            override fun matches(): Boolean {
                val run = ruleSet.ortResult.advisor ?: return false
                return run.getVulnerabilities(pkg.metadata.id).isNotEmpty()
            }
        }
    }

    /**
     * A [RuleMatcher] that checks whether any vulnerability for the [package][pkg] has a
     * [reference][Vulnerability.references] with a [score][VulnerabilityReference.score] that equals or is
     * greater than [scoreThreshold] according to the [scoringSystem]. If the reference provides no score but a
     * [severity][VulnerabilityReference.severity], the threshold is mapped to a qualitative rating for comparison.
     */
    fun hasVulnerability(scoreThreshold: Float, scoringSystem: String) =
        object : RuleMatcher {
            override val description = "hasVulnerability($scoreThreshold, $scoringSystem)"

            override fun matches(): Boolean {
                val run = ruleSet.ortResult.advisor ?: return false
                val matchingSystems = run.getVulnerabilities(pkg.metadata.id).asSequence()
                    .filter { !ruleSet.resolutionProvider.isResolved(it) }
                    .flatMap { it.references }
                    .filter { it.scoringSystem == scoringSystem }

                val scores = matchingSystems.mapNotNull {
                    it.score ?: scoreFromSeverity(it)
                }

                return scores.any { it >= scoreThreshold }
            }

            /**
             * Map the qualitative severity of the given [reference] to a numeric score according to the ratings
             * defined for the scoring systems. Return *null* if no severity is defined or the scoring system is not
             * supported.
             */
            private fun scoreFromSeverity(reference: VulnerabilityReference): Float? =
                reference.scoringSystem?.let { system ->
                    reference.severity?.let { severity ->
                        when {
                            Cvss2Rating.PREFIXES.any { system.startsWith(it) } ->
                                enumValueOf<Cvss2Rating>(severity).upperBound

                            Cvss3Rating.PREFIXES.any { system.startsWith(it) } ->
                                enumValueOf<Cvss3Rating>(severity).upperBound

                            Cvss4Rating.PREFIXES.any { system.startsWith(it) } ->
                                enumValueOf<Cvss4Rating>(severity).upperBound

                            else -> null
                        }
                    }
                }
        }

    /** A [RuleMatcher] that checks if the [package][pkg] has any concluded, declared, or detected license. */
    fun hasLicense() =
        object : RuleMatcher {
            override val description = "hasLicense()"

            override fun matches() = resolvedLicenseInfo.licenses.any { it.license.isPresent() }
        }

    /** A [RuleMatcher] that checks if the [package][pkg] has any concluded license. */
    fun hasConcludedLicense() =
        object : RuleMatcher {
            override val description = "hasConcludedLicense()"

            override fun matches(): Boolean {
                val concludedLicense = resolvedLicenseInfo.licenseInfo.concludedLicenseInfo.concludedLicense
                return concludedLicense != null && concludedLicense.toString() != SpdxConstants.NOASSERTION
            }
        }

    /** A [RuleMatcher] that checks if the [package][pkg] has any detected license. */
    fun hasDetectedLicense() =
        object : RuleMatcher {
            override val description = "hasDetected()"

            override fun matches(): Boolean =
                resolvedLicenseInfo.effectiveLicense(LicenseView.ONLY_DETECTED)?.isPresent() ?: false
        }

    /** A [RuleMatcher] which checks if the [package][pkg] provenance has been resolved. */
    fun hasResolvedProvenance() =
        object : RuleMatcher {
            override val description: String get() = "hasResolvedProvenance(${pkg.metadata.id.toCoordinates()})"

            override fun matches(): Boolean {
                val scannerRun = ruleSet.ortResult.scanner ?: return false
                return scannerRun.provenances.singleOrNull { it.id == pkg.metadata.id }?.packageProvenance != null
            }
        }

    /** A [RuleMatcher] which checks if the [package][pkg] provenance has at least one scan result. */
    fun hasScanResult() =
        object : RuleMatcher {
            override val description: String get() = "hasScanResult(${pkg.metadata.id.toCoordinates()})"

            override fun matches(): Boolean = ruleSet.ortResult.getScanResultsForId(pkg.metadata.id).isNotEmpty()
        }

    /** A [RuleMatcher] that checks if the [package][pkg] is [excluded][Excludes]. */
    fun isExcluded() =
        object : RuleMatcher {
            override val description = "isExcluded()"

            override fun matches() = ruleSet.ortResult.isExcluded(pkg.metadata.id)
        }

    /**
     * A [RuleMatcher] that checks if the [identifier][Package.id] of the [package][pkg] belongs to one of the provided
     * organization [names][Identifier.isFromOrg].
     */
    fun isFromOrg(vararg names: String) =
        object : RuleMatcher {
            override val description = "isFromOrg(${names.joinToString()})"

            override fun matches() = pkg.metadata.id.isFromOrg(*names)
        }

    /** A [RuleMatcher] that checks whether the [package][pkg] is metadata only. */
    fun isMetadataOnly() =
        object : RuleMatcher {
            override val description = "isMetadataOnly()"

            override fun matches() = pkg.metadata.isMetadataOnly
        }

    /** A [RuleMatcher] that checks if the [package][pkg] was created from a [Project]. */
    fun isProject() =
        object : RuleMatcher {
            override val description = "isProject()"

            override fun matches() = ruleSet.ortResult.isProject(pkg.metadata.id)
        }

    /** A [RuleMatcher] that checks if the [identifier type][Identifier.type] of the [package][pkg] equals [type]. */
    fun isType(type: String) =
        object : RuleMatcher {
            override val description = "isType($type)"

            override fun matches() = pkg.metadata.id.type == type
        }

    /** A DSL function to configure a [LicenseRule] and add it to this rule. */
    fun licenseRule(
        name: String,
        licenseView: LicenseView,
        filterExcluded: Boolean = true,
        separateEvaluationPerSource: Boolean = true,
        block: LicenseRule.() -> Unit
    ) {
        val effectiveResolvedLicenseInfo = resolvedLicenseInfo
            .run { if (filterExcluded) filterExcluded() else this }
            .filter(licenseView, filterSources = true)
            .applyChoices(ruleSet.ortResult.getLicenseChoicesForId(pkg.metadata.id), licenseView)

        effectiveResolvedLicenseInfo.forEach { resolvedLicense ->
            if (separateEvaluationPerSource) {
                resolvedLicense.sources.forEach { licenseSource ->
                    licenseRules += LicenseRule(name, resolvedLicense, enumSetOf(licenseSource)).apply(block)
                }
            } else {
                licenseRules += LicenseRule(name, resolvedLicense, resolvedLicense.sources).apply(block)
            }
        }
    }

    fun issue(severity: Severity, message: String, howToFix: String) =
        issue(severity, pkg.metadata.id, null, enumSetOf(), message, howToFix)

    /** Add a [hint][Severity.HINT] to the list of [violations]. */
    fun hint(message: String, howToFix: String) = hint(pkg.metadata.id, null, enumSetOf(), message, howToFix)

    /** Add a [warning][Severity.WARNING] to the list of [violations]. */
    fun warning(message: String, howToFix: String) = warning(pkg.metadata.id, null, enumSetOf(), message, howToFix)

    /** Add an [error][Severity.ERROR] to the list of [violations]. */
    fun error(message: String, howToFix: String) = error(pkg.metadata.id, null, enumSetOf(), message, howToFix)

    /** A [Rule] to check a single license of the [package][pkg]. */
    inner class LicenseRule(
        name: String,

        /** The [ResolvedLicense]. */
        val resolvedLicense: ResolvedLicense,

        /**
         * The license sources to evaluate the rule for. Must not be empty and be contained in the [resolvedLicense].
         */
        val licenseSources: EnumSet<LicenseSource>
    ) : Rule(ruleSet, name) {
        init {
            require(licenseSources.isNotEmpty()) {
                "The given license sources must not be empty."
            }

            val invalidLicenseSources = licenseSources - resolvedLicense.sources
            require(invalidLicenseSources.isEmpty()) {
                "The license sources $invalidLicenseSources are not part of the resolved license."
            }
        }

        /** Backwards compatibility */
        @Suppress("unused") // This is intended to be used by rule implementations.
        val licenseSource by lazy {
            requireNotNull(licenseSources.singleOrNull()) {
                "The license source is ambiguous. Please use the licenseSources property instead."
            }
        }

        /** A shortcut for the [license][ResolvedLicense.license] in [resolvedLicense]. */
        val license = resolvedLicense.license

        /**
         * A helper function to access [PackageRule.pkg] in extension functions for [LicenseRule], required because the
         * properties of the outer class [PackageRule] cannot be accessed from an extension function.
         */
        fun pkg() = pkg

        override val description = "\tEvaluating license rule '$name' for $licenseSources license " +
            "'${resolvedLicense.license}'."

        override fun issueSource() =
            "$name - ${pkg.metadata.id.toCoordinates()} - ${resolvedLicense.license} ($licenseSources})"

        /**
         * A [RuleMatcher] that checks if a [detected][LicenseSource.DETECTED] license is
         * [excluded][ResolvedLicense.isDetectedExcluded].
         */
        fun isExcluded() =
            object : RuleMatcher {
                override val description = "isDetectedExcluded($license)"

                override fun matches() =
                    licenseSources.singleOrNull() == LicenseSource.DETECTED && resolvedLicense.isDetectedExcluded
            }

        /** A [RuleMatcher] that checks if the [license] is a valid SPDX license. */
        fun isSpdxLicense() =
            object : RuleMatcher {
                override val description = "isSpdxLicense($license)"

                override fun matches() =
                    when (license) {
                        !is SpdxLicenseReferenceExpression ->
                            license.isValid(SpdxExpression.Strictness.ALLOW_DEPRECATED)

                        else -> false
                    }
            }

        fun issue(severity: Severity, message: String, howToFix: String) =
            issue(severity, pkg.metadata.id, license, licenseSources, message, howToFix)

        /** Add a [hint][Severity.HINT] to the list of [violations]. */
        fun hint(message: String, howToFix: String) = hint(pkg.metadata.id, license, licenseSources, message, howToFix)

        /** Add a [warning][Severity.WARNING] to the list of [violations]. */
        fun warning(message: String, howToFix: String) =
            warning(pkg.metadata.id, license, licenseSources, message, howToFix)

        /** Add an [error][Severity.ERROR] to the list of [violations]. */
        fun error(message: String, howToFix: String) =
            error(pkg.metadata.id, license, licenseSources, message, howToFix)
    }
}
