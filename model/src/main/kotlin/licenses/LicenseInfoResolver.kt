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

package org.ossreviewtoolkit.model.licenses

import java.util.concurrent.ConcurrentHashMap

import org.ossreviewtoolkit.model.ArtifactProvenance
import org.ossreviewtoolkit.model.CopyrightFinding
import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.KnownProvenance
import org.ossreviewtoolkit.model.LicenseFinding
import org.ossreviewtoolkit.model.LicenseSource
import org.ossreviewtoolkit.model.Provenance
import org.ossreviewtoolkit.model.RepositoryProvenance
import org.ossreviewtoolkit.model.TextLocation
import org.ossreviewtoolkit.model.UnknownProvenance
import org.ossreviewtoolkit.model.config.CopyrightGarbage
import org.ossreviewtoolkit.model.config.LicenseFilePatterns
import org.ossreviewtoolkit.model.config.PathExclude
import org.ossreviewtoolkit.model.utils.FileArchiver
import org.ossreviewtoolkit.model.utils.FindingCurationMatcher
import org.ossreviewtoolkit.model.utils.FindingsMatcher
import org.ossreviewtoolkit.model.utils.FindingsMatcherResult
import org.ossreviewtoolkit.model.utils.PathLicenseMatcher
import org.ossreviewtoolkit.model.utils.prependedPath
import org.ossreviewtoolkit.utils.common.DeleteOnExitHook
import org.ossreviewtoolkit.utils.common.FileMatcher
import org.ossreviewtoolkit.utils.common.div
import org.ossreviewtoolkit.utils.common.safeDeleteRecursively
import org.ossreviewtoolkit.utils.ort.createOrtTempDir
import org.ossreviewtoolkit.utils.ort.runBlocking
import org.ossreviewtoolkit.utils.spdxexpression.SpdxSingleLicenseExpression

class LicenseInfoResolver(
    private val provider: LicenseInfoProvider,
    private val copyrightGarbage: CopyrightGarbage,
    val addAuthorsToCopyrights: Boolean,
    val archiver: FileArchiver?,
    val licenseFilePatterns: LicenseFilePatterns = LicenseFilePatterns.DEFAULT
) {
    private val resolvedLicenseInfo = ConcurrentHashMap<Identifier, ResolvedLicenseInfo>()
    private val resolvedLicenseFiles = ConcurrentHashMap<Identifier, ResolvedLicenseFileInfo>()
    private val findingsMatcher = FindingsMatcher(PathLicenseMatcher(licenseFilePatterns))
    private val pathLicenseMatcher: PathLicenseMatcher
    private val licenseFileMatcher: FileMatcher

    init {
        val patterns = LicenseFilePatterns(
            licenseFilenames = licenseFilePatterns.licenseFilenames,
            noticeFilenames = emptySet(),
            patentFilenames = licenseFilePatterns.patentFilenames,
            otherLicenseFilenames = emptySet()
        )

        pathLicenseMatcher = PathLicenseMatcher(licenseFilePatterns = patterns)
        licenseFileMatcher = FileMatcher(patterns.allLicenseFilenames.map { "**/$it" }, ignoreCase = true)
    }

    /** Get the [ResolvedLicenseInfo] for the project or package identified by [id]. */
    fun resolveLicenseInfo(id: Identifier): ResolvedLicenseInfo =
        resolvedLicenseInfo.getOrPut(id) { createLicenseInfo(id) }

    /**
     * Get the [ResolvedLicenseFileInfo] for the project or package identified by [id]. Requires an [archiver] to be
     * configured, otherwise always returns empty results. To determine the applicable license files the files in
     * the archive are matched against path excludes and the configured license and patent file patterns (see
     * [LicenseFilePatterns]) as follows:
     *
     * 1. For a repository provenance, all filenames in the VCS path are matched. If there are matches, then these are
     *    used as the result, otherwise that search is repeated recursively in the parent directory.
     * 2. For an artifact provenance, all filenames in the root directory are matched. If there are matches, then these
     *    are used as the result, otherwise that search is repeated in all child directories of the root directory, and
     *    the matching files in all these child directories are the result.
     */
    fun resolveLicenseFiles(id: Identifier): ResolvedLicenseFileInfo =
        resolvedLicenseFiles.getOrPut(id) { createLicenseFileInfo(id) }

    private fun createLicenseInfo(id: Identifier): ResolvedLicenseInfo {
        val licenseInfo = provider.get(id)

        val concludedLicenses = licenseInfo.concludedLicenseInfo.concludedLicense?.decompose().orEmpty()
        val declaredLicenses = licenseInfo.declaredLicenseInfo.processed.decompose()

        val resolvedLicenses = mutableMapOf<SpdxSingleLicenseExpression, ResolvedLicenseBuilder>()

        fun SpdxSingleLicenseExpression.builder() = resolvedLicenses.getOrPut(this) { ResolvedLicenseBuilder(this) }

        // Handle concluded licenses.
        concludedLicenses.forEach { license ->
            license.builder().apply {
                licenseInfo.concludedLicenseInfo.concludedLicense?.also {
                    originalExpressions += ResolvedOriginalExpression(expression = it, source = LicenseSource.CONCLUDED)
                }

                licenseInfo.declaredLicenseInfo.authors.takeIf { it.isNotEmpty() && addAuthorsToCopyrights }?.also {
                    locations += resolveCopyrightFromAuthors(it)
                }
            }
        }

        // Handle declared licenses.
        declaredLicenses.forEach { license ->
            license.builder().apply {
                licenseInfo.declaredLicenseInfo.processed.spdxExpression?.also {
                    originalExpressions += ResolvedOriginalExpression(expression = it, source = LicenseSource.DECLARED)
                }

                originalDeclaredLicenses += licenseInfo.declaredLicenseInfo.processed.mapped.filterValues {
                    it == license
                }.keys

                licenseInfo.declaredLicenseInfo.authors.takeIf { it.isNotEmpty() && addAuthorsToCopyrights }?.also {
                    locations += resolveCopyrightFromAuthors(it)
                }
            }
        }

        // Handle detected licenses.
        val copyrightGarbageFindings = mutableMapOf<Provenance, Set<CopyrightFinding>>()
        val filteredDetectedLicenseInfo =
            licenseInfo.detectedLicenseInfo.filterCopyrightGarbage(copyrightGarbageFindings)

        val curationMatcher = FindingCurationMatcher()
        val allFindings = licenseInfo.detectedLicenseInfo.findings zip filteredDetectedLicenseInfo.findings
        val curatedFindings = allFindings.map { (originalFindings, findings) ->
            val curationResults = curationMatcher.applyAll(
                findings.licenses,
                findings.licenseFindingCurations,
                findings.relativeFindingsPath
            )

            CuratedFindings(findings, originalFindings.copyrights, curationResults)
        }

        val unmatchedCopyrights = mutableMapOf<Provenance, MutableSet<ResolvedCopyrightFinding>>()
        val resolvedFindings = mutableListOf<ResolvedFindings>()
        val resolvedLocations = resolveLocations(curatedFindings, unmatchedCopyrights, resolvedFindings)
        val detectedLicenses = curatedFindings.flatMapTo(mutableSetOf()) { curated ->
            val findings = curated.findings

            curated.curationResults.mapNotNull { curationResult ->
                val licenseFinding = curationResult.curatedFinding ?: return@mapNotNull null

                licenseFinding.license to findings.pathExcludes.any { pathExclude ->
                    pathExclude.matches(licenseFinding.location.prependedPath(findings.relativeFindingsPath))
                }
            }
        }.groupBy(keySelector = { it.first }, valueTransform = { it.second }).mapValues { (_, excluded) ->
            excluded.all { it }
        }

        resolvedLocations.keys.forEach { license ->
            license.builder().apply {
                resolvedLocations[license]?.also { locations += it }

                originalExpressions += detectedLicenses.entries.filter { (expression, _) ->
                    license in expression.decompose()
                }.map { (expression, isDetectedExcluded) ->
                    ResolvedOriginalExpression(expression, LicenseSource.DETECTED, isDetectedExcluded)
                }
            }
        }

        return ResolvedLicenseInfo(
            id,
            licenseInfo,
            resolvedLicenses.values.map { it.build() },
            copyrightGarbageFindings,
            unmatchedCopyrights,
            resolvedFindings
        )
    }

    private fun DetectedLicenseInfo.filterCopyrightGarbage(
        copyrightGarbageFindings: MutableMap<Provenance, Set<CopyrightFinding>>
    ): DetectedLicenseInfo {
        val filteredFindings = findings.map { finding ->
            val [copyrightGarbage, copyrightFindings] = finding.copyrights.partition { copyrightFinding ->
                copyrightFinding.statement in copyrightGarbage
            }

            // There can be multiple findings for the same provenance, for example if multiple scanners were used.
            copyrightGarbageFindings.merge(finding.provenance, copyrightGarbage.toSet()) { existing, new ->
                existing + new
            }

            finding.copy(copyrights = copyrightFindings.toSet())
        }

        return DetectedLicenseInfo(filteredFindings)
    }

    private fun resolveLocations(
        curatedFindings: List<CuratedFindings>,
        unmatchedCopyrights: MutableMap<Provenance, MutableSet<ResolvedCopyrightFinding>>,
        resolvedFindings: MutableList<ResolvedFindings>
    ): Map<SpdxSingleLicenseExpression, Set<ResolvedLicenseLocation>> {
        val resolvedLocations = mutableMapOf<SpdxSingleLicenseExpression, MutableSet<ResolvedLicenseLocation>>()

        curatedFindings.forEach { curated ->
            val findings = curated.findings
            val licenseCurationResults = curated.curationResults.associateBy { it.curatedFinding }

            // License findings that are mapped to null are not part of the resolved licenses, they are only contained
            // in the resolved findings.
            val curatedLicenseFindings = licenseCurationResults.keys.filterNotNull().toSet()
            val matchResult = findingsMatcher.match(curatedLicenseFindings, findings.copyrights)

            matchResult.matchedFindings.forEach { (licenseFinding, copyrightFindings) ->
                val resolvedCopyrightFindings = resolveCopyrights(
                    copyrightFindings,
                    findings.pathExcludes,
                    findings.relativeFindingsPath
                )

                // Only the first curation for the license finding is recorded here. All curations and original
                // findings are contained in the resolved findings.
                val appliedCuration =
                    licenseCurationResults.getValue(licenseFinding).originalFindings.firstOrNull()?.second

                val matchingPathExcludes = findings.pathExcludes.filter {
                    it.matches(licenseFinding.location.prependedPath(findings.relativeFindingsPath))
                }

                licenseFinding.license.decompose().forEach { singleLicense ->
                    resolvedLocations.getOrPut(singleLicense) { mutableSetOf() } += ResolvedLicenseLocation(
                        findings.provenance,
                        licenseFinding.location,
                        appliedCuration = appliedCuration,
                        matchingPathExcludes = matchingPathExcludes,
                        copyrights = resolvedCopyrightFindings
                    )
                }
            }

            unmatchedCopyrights.getOrPut(findings.provenance) { mutableSetOf() } += resolveCopyrights(
                copyrightFindings = matchResult.unmatchedCopyrights,
                pathExcludes = findings.pathExcludes,
                relativeFindingsPath = findings.relativeFindingsPath
            )

            resolvedFindings += resolveFindings(curated, matchResult)
        }

        return resolvedLocations
    }

    private fun resolveFindings(curated: CuratedFindings, matchResult: FindingsMatcherResult): ResolvedFindings {
        val findings = curated.findings

        fun TextLocation.matchingPathExcludes() =
            findings.pathExcludes.filter { it.matches(prependedPath(findings.relativeFindingsPath)) }

        val curationResultsByOriginalFinding = buildMap {
            curated.curationResults.forEach { curationResult ->
                curationResult.originalFindings.forEach { (originalFinding, curation) ->
                    put(originalFinding, curation to curationResult.curatedFinding)
                }
            }
        }

        val resolvedLicenseFindings = findings.licenses.map { originalFinding ->
            // Findings without an entry were not curated, so they are their own curated finding.
            val (curation, curatedFinding) = curationResultsByOriginalFinding[originalFinding]
                ?: (null to originalFinding)

            ResolvedLicenseFinding(
                originalFinding = originalFinding,
                appliedCuration = curation,
                curatedFinding = curatedFinding,
                matchingPathExcludes = originalFinding.location.matchingPathExcludes()
            )
        }

        val matchedLicenseFindings = mutableMapOf<CopyrightFinding, MutableSet<LicenseFinding>>()
        matchResult.matchedFindings.forEach { (licenseFinding, copyrightFindings) ->
            copyrightFindings.forEach { matchedLicenseFindings.getOrPut(it) { mutableSetOf() } += licenseFinding }
        }

        val resolvedCopyrightMatches = curated.originalCopyrights.map { copyrightFinding ->
            ResolvedCopyrightMatch(
                finding = copyrightFinding,
                isGarbage = copyrightFinding !in findings.copyrights,
                matchedLicenseFindings = matchedLicenseFindings[copyrightFinding].orEmpty(),
                matchingPathExcludes = copyrightFinding.location.matchingPathExcludes()
            )
        }

        return ResolvedFindings(
            provenance = findings.provenance,
            relativeFindingsPath = findings.relativeFindingsPath,
            licenses = resolvedLicenseFindings,
            copyrights = resolvedCopyrightMatches
        )
    }

    private fun resolveCopyrights(
        copyrightFindings: Set<CopyrightFinding>,
        pathExcludes: List<PathExclude>,
        relativeFindingsPath: String
    ): Set<ResolvedCopyrightFinding> =
        copyrightFindings.mapTo(mutableSetOf()) { finding ->
            val matchingPathExcludes = pathExcludes.filter {
                it.matches(finding.location.prependedPath(relativeFindingsPath))
            }

            ResolvedCopyrightFinding(finding.statement, finding.location, matchingPathExcludes)
        }

    private fun createLicenseFileInfo(id: Identifier): ResolvedLicenseFileInfo {
        val licenseFiles = provider.get(id).detectedLicenseInfo.findings.flatMap { findings ->
            val provenance = findings.provenance as? KnownProvenance ?: return@flatMap emptySet()
            resolveLicenseFiles(id, provenance, findings.pathExcludes)
        }

        return ResolvedLicenseFileInfo(id, licenseFiles)
    }

    private fun resolveLicenseFiles(
        id: Identifier,
        provenance: KnownProvenance,
        pathExcludes: Collection<PathExclude>
    ): List<ResolvedLicenseFile> {
        if (archiver == null) return emptyList()
        val archiveDir = createOrtTempDir("archive")

        val licenseInfo = resolveLicenseInfo(id)

        if (!runBlocking { archiver.unarchive(archiveDir, provenance) }) {
            archiveDir.safeDeleteRecursively()
            return emptyList()
        }

        DeleteOnExitHook.scheduleDeletion(archiveDir)

        val relativeFilePaths = archiveDir.walk().filter { it.isFile }.mapTo(mutableSetOf()) {
            it.relativeTo(archiveDir).invariantSeparatorsPath
        }.filterNot { path ->
            pathExcludes.any { it.matches(path) }
        }

        val rootLicenseFiles = when (provenance) {
            is RepositoryProvenance -> pathLicenseMatcher.getApplicableLicenseFilesForDirectories(
                relativeFilePaths = relativeFilePaths,
                directories = listOf(provenance.vcsInfo.path)
            ).values.single()

            is ArtifactProvenance ->
                // Limit the search to the root directory and one level below, to not deviate too far from the previous
                // behavior (root level only), but still being able to match license files in artifacts which have
                // all their files in a single top level directory, or in the META-INF directory in case of Maven.
                relativeFilePaths.filter { licenseFileMatcher.matches(it) }
                    .groupBy { path -> path.count { char -> char == '/' } }
                    .filter { it.key < 2 }
                    .minByOrNull { it.key }
                    ?.value.orEmpty()
        }

        return rootLicenseFiles.map { relativePath ->
            val file = archiveDir / relativePath

            ResolvedLicenseFile(
                provenance = provenance,
                licenseInfo.filter(provenance, relativePath),
                relativePath,
                file
            )
        }
    }

    private fun resolveCopyrightFromAuthors(authors: Set<String>): ResolvedLicenseLocation =
        ResolvedLicenseLocation(
            provenance = UnknownProvenance,
            location = UNDEFINED_TEXT_LOCATION,
            appliedCuration = null,
            matchingPathExcludes = emptyList(),
            copyrights = authors.mapTo(mutableSetOf()) { author ->
                val statement = "Copyright (C) $author".takeUnless {
                    author.contains("Copyright", ignoreCase = true)
                } ?: author

                ResolvedCopyrightFinding(
                    statement = statement,
                    location = UNDEFINED_TEXT_LOCATION,
                    matchingPathExcludes = emptyList()
                )
            }
        )
}

/**
 * The [findings] of a provenance without copyright garbage, together with the [originalCopyrights] including copyright
 * garbage, and the [curationResults] of applying the license finding curations.
 */
private class CuratedFindings(
    val findings: Findings,
    val originalCopyrights: Set<CopyrightFinding>,
    val curationResults: List<LicenseFindingCurationResult>
)

private class ResolvedLicenseBuilder(val license: SpdxSingleLicenseExpression) {
    val originalDeclaredLicenses = mutableSetOf<String>()
    val originalExpressions = mutableSetOf<ResolvedOriginalExpression>()
    val locations = mutableSetOf<ResolvedLicenseLocation>()

    fun build() = ResolvedLicense(license, originalDeclaredLicenses, originalExpressions, locations)
}

private val UNDEFINED_TEXT_LOCATION = TextLocation(".", TextLocation.UNKNOWN_LINE, TextLocation.UNKNOWN_LINE)
