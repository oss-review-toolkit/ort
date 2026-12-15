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

package org.ossreviewtoolkit.model.licenses

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.collections.containExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.beNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import org.ossreviewtoolkit.model.ArtifactProvenance
import org.ossreviewtoolkit.model.CopyrightFinding
import org.ossreviewtoolkit.model.Hash
import org.ossreviewtoolkit.model.HashAlgorithm
import org.ossreviewtoolkit.model.Identifier
import org.ossreviewtoolkit.model.LicenseFinding
import org.ossreviewtoolkit.model.RemoteArtifact
import org.ossreviewtoolkit.model.RepositoryProvenance
import org.ossreviewtoolkit.model.TextLocation
import org.ossreviewtoolkit.model.VcsInfo
import org.ossreviewtoolkit.model.VcsType
import org.ossreviewtoolkit.model.config.CopyrightGarbage
import org.ossreviewtoolkit.model.config.LicenseFindingCuration
import org.ossreviewtoolkit.model.config.LicenseFindingCurationReason
import org.ossreviewtoolkit.model.config.PathExclude
import org.ossreviewtoolkit.model.config.PathExcludeReason
import org.ossreviewtoolkit.model.licenses.ResolvedLicenseFinding.Outcome
import org.ossreviewtoolkit.model.utils.FindingCurationMatcher
import org.ossreviewtoolkit.model.utils.FindingsMatcher
import org.ossreviewtoolkit.model.utils.prependedPath
import org.ossreviewtoolkit.utils.ort.DeclaredLicenseProcessor
import org.ossreviewtoolkit.utils.spdx.SpdxConstants
import org.ossreviewtoolkit.utils.spdxexpression.SpdxLicenseChoice
import org.ossreviewtoolkit.utils.spdxexpression.toSpdx

private val ID = Identifier("Maven:org.ossreviewtoolkit:example:1.0.0")

private val REPOSITORY_PROVENANCE = RepositoryProvenance(
    vcsInfo = VcsInfo(
        type = VcsType.GIT,
        url = "https://github.com/oss-review-toolkit/example.git",
        revision = "main"
    ),
    resolvedRevision = "0000000000000000000000000000000000000000"
)

private val ARTIFACT_PROVENANCE = ArtifactProvenance(
    sourceArtifact = RemoteArtifact(
        url = "https://example.com/example-1.0.0-sources.jar",
        hash = Hash("0000000000000000000000000000000000000000", HashAlgorithm.SHA1)
    )
)

private const val GARBAGE = "Copyright (C) garbage"
private val COPYRIGHT_GARBAGE = setOf(GARBAGE)

// The license findings of the repository provenance.
private val UNCHANGED = LicenseFinding("MIT", TextLocation("src/unchanged.c", 1, 10), score = 100.0f)
private val SINGLE_TO_COMPOUND = LicenseFinding("GPL-2.0-only", TextLocation("src/dual.c", 1, 5), score = 90.0f)
private val MERGED_1 = LicenseFinding("BSD-2-Clause", TextLocation("src/merged.c", 1, 20))
private val MERGED_2 = LicenseFinding("BSD-3-Clause", TextLocation("src/merged.c", 1, 20))
private val REMOVED = LicenseFinding("GPL-3.0-only", TextLocation("src/false-positive.c", 3))
private val EXCLUDED = LicenseFinding("Apache-2.0", TextLocation("test/excluded.c", 1, 2))
private val REMOVED_EXCLUDED = LicenseFinding("LGPL-2.1-only", TextLocation("test/removed.c", 1))
private val SAME_LOCATION_1 = LicenseFinding("MIT", TextLocation("src/same.c", 1, 10))
private val SAME_LOCATION_2 = LicenseFinding("Zlib", TextLocation("src/same.c", 1, 10))
private val CURATED_TO_DETECTED = LicenseFinding("BSD-3-Clause", TextLocation("src/equal.c", 1, 10))
private val DETECTED_AS_CURATED = LicenseFinding("MIT", TextLocation("src/equal.c", 1, 10))
private val ROOT_LICENSE = LicenseFinding("Apache-2.0", TextLocation("LICENSE", 1, 200))

// The copyright findings of the repository provenance.
private val COPYRIGHT_MATCHED = CopyrightFinding("Copyright (C) 2020 Matched", TextLocation("src/unchanged.c", 1))
private val COPYRIGHT_GARBAGE_FINDING = CopyrightFinding(GARBAGE, TextLocation("src/unchanged.c", 2))
private val COPYRIGHT_MERGED = CopyrightFinding("Copyright (C) 2020 Merged", TextLocation("src/merged.c", 1))
private val COPYRIGHT_SAME_LOCATION = CopyrightFinding("Copyright (C) 2020 Same", TextLocation("src/same.c", 1))
private val COPYRIGHT_ROOT = CopyrightFinding("Copyright (C) 2020 Root", TextLocation("src/no-license.c", 1))
private val COPYRIGHT_REMOVED = CopyrightFinding("Copyright (C) 2020 Removed", TextLocation("src/false-positive.c", 1))
private val COPYRIGHT_EXCLUDED = CopyrightFinding("Copyright (C) 2020 Excluded", TextLocation("test/excluded.c", 1))
private val COPYRIGHT_GARBAGE_EXCLUDED = CopyrightFinding(GARBAGE, TextLocation("test/excluded.c", 5))

private val COMPOUND_CURATION = LicenseFindingCuration(
    path = "src/dual.c",
    startLines = listOf(1),
    lineCount = 5,
    detectedLicense = "GPL-2.0-only".toSpdx(),
    concludedLicense = "MIT OR Apache-2.0".toSpdx(),
    reason = LicenseFindingCurationReason.INCORRECT,
    comment = "The file is dual licensed."
)

private val MERGE_CURATION = LicenseFindingCuration(
    path = "src/merged.c",
    concludedLicense = "ISC".toSpdx(),
    reason = LicenseFindingCurationReason.INCORRECT,
    comment = "The scanner misdetected the ISC license."
)

private val NONE_CURATION = LicenseFindingCuration(
    path = "src/false-positive.c",
    concludedLicense = SpdxConstants.NONE.toSpdx(),
    reason = LicenseFindingCurationReason.CODE,
    comment = "Not a license."
)

private val NONE_EXCLUDED_CURATION = NONE_CURATION.copy(path = "test/removed.c")

private val EQUAL_CURATION = LicenseFindingCuration(
    path = "src/equal.c",
    detectedLicense = "BSD-3-Clause".toSpdx(),
    concludedLicense = "MIT".toSpdx(),
    reason = LicenseFindingCurationReason.INCORRECT
)

private val TEST_EXCLUDE = PathExclude("test/**", PathExcludeReason.TEST_OF)
private val DOCS_EXCLUDE = PathExclude("docs/**", PathExcludeReason.DOCUMENTATION_OF)

private val REPOSITORY_FINDINGS = Findings(
    provenance = REPOSITORY_PROVENANCE,
    licenses = setOf(
        UNCHANGED, SINGLE_TO_COMPOUND, MERGED_1, MERGED_2, REMOVED, EXCLUDED, REMOVED_EXCLUDED, SAME_LOCATION_1,
        SAME_LOCATION_2, CURATED_TO_DETECTED, DETECTED_AS_CURATED, ROOT_LICENSE
    ),
    copyrights = setOf(
        COPYRIGHT_MATCHED, COPYRIGHT_GARBAGE_FINDING, COPYRIGHT_MERGED, COPYRIGHT_SAME_LOCATION, COPYRIGHT_ROOT,
        COPYRIGHT_REMOVED, COPYRIGHT_EXCLUDED, COPYRIGHT_GARBAGE_EXCLUDED
    ),
    licenseFindingCurations = listOf(
        COMPOUND_CURATION, MERGE_CURATION, NONE_CURATION, NONE_EXCLUDED_CURATION, EQUAL_CURATION
    ),
    pathExcludes = listOf(TEST_EXCLUDE),
    relativeFindingsPath = ""
)

// The findings of the artifact provenance, which has no root license file.
private val ARTIFACT_LICENSE = LicenseFinding("MIT", TextLocation("lib/a.js", 1, 5))
private val ARTIFACT_COPYRIGHT_MATCHED = CopyrightFinding("Copyright (C) 2021 Matched", TextLocation("lib/a.js", 1))
private val ARTIFACT_COPYRIGHT_UNMATCHED = CopyrightFinding("Copyright (C) 2021 Unmatched", TextLocation("lib/b.js", 1))
private val ARTIFACT_COPYRIGHT_UNMATCHED_EXCLUDED =
    CopyrightFinding("Copyright (C) 2021 Excluded", TextLocation("docs/index.md", 1))
private val ARTIFACT_COPYRIGHT_GARBAGE = CopyrightFinding(GARBAGE, TextLocation("lib/b.js", 2))

private val ARTIFACT_FINDINGS = Findings(
    provenance = ARTIFACT_PROVENANCE,
    licenses = setOf(ARTIFACT_LICENSE),
    copyrights = setOf(
        ARTIFACT_COPYRIGHT_MATCHED, ARTIFACT_COPYRIGHT_UNMATCHED, ARTIFACT_COPYRIGHT_UNMATCHED_EXCLUDED,
        ARTIFACT_COPYRIGHT_GARBAGE
    ),
    licenseFindingCurations = emptyList(),
    pathExcludes = listOf(DOCS_EXCLUDE),
    relativeFindingsPath = ""
)

class LicenseInfoResolverFindingsTest : WordSpec({
    "The resolved findings" should {
        val result = resolve(REPOSITORY_FINDINGS, ARTIFACT_FINDINGS)

        "contain one entry for each findings in the same order" {
            result.resolvedFindings.map { it.provenance } should
                containExactly(REPOSITORY_PROVENANCE, ARTIFACT_PROVENANCE)
        }

        "provide the same information as the matchers for each provenance" {
            val (repository, artifact) = result.resolvedFindings

            repository.toMatcherResults() shouldBe REPOSITORY_FINDINGS.applyMatchers(COPYRIGHT_GARBAGE)
            artifact.toMatcherResults() shouldBe ARTIFACT_FINDINGS.applyMatchers(COPYRIGHT_GARBAGE)
        }

        "contain each original license finding exactly once" {
            val (repository, artifact) = result.resolvedFindings

            repository.licenses.map { it.originalFinding } should
                containExactlyInAnyOrder(REPOSITORY_FINDINGS.licenses)
            artifact.licenses.map { it.originalFinding } should containExactly(ARTIFACT_LICENSE)
        }

        "contain an unchanged finding" {
            with(result.licenseFinding(UNCHANGED)) {
                outcome shouldBe Outcome.UNCHANGED
                appliedCuration should beNull()
                curatedFinding shouldBe UNCHANGED
                matchingPathExcludes should beEmpty()
            }
        }

        "contain the whole expression of a finding curated to a compound expression" {
            with(result.licenseFinding(SINGLE_TO_COMPOUND)) {
                outcome shouldBe Outcome.CURATED
                appliedCuration shouldBe COMPOUND_CURATION
                curatedFinding shouldBe SINGLE_TO_COMPOUND.copy(license = "MIT OR Apache-2.0".toSpdx())
            }
        }

        "contain the curation for each of the findings merged by a curation" {
            val merged1 = result.licenseFinding(MERGED_1)
            val merged2 = result.licenseFinding(MERGED_2)

            merged1.outcome shouldBe Outcome.CURATED
            merged1.appliedCuration shouldBe MERGE_CURATION
            merged2.outcome shouldBe Outcome.CURATED
            merged2.appliedCuration shouldBe MERGE_CURATION
            merged1.curatedFinding shouldBe LicenseFinding("ISC", TextLocation("src/merged.c", 1, 20))
            merged2.curatedFinding shouldBe merged1.curatedFinding
        }

        "contain removed findings without adding them to the resolved licenses" {
            with(result.licenseFinding(REMOVED)) {
                outcome shouldBe Outcome.REMOVED
                appliedCuration shouldBe NONE_CURATION
                curatedFinding should beNull()
                matchingPathExcludes should beEmpty()
            }

            with(result.licenseFinding(REMOVED_EXCLUDED)) {
                outcome shouldBe Outcome.REMOVED
                appliedCuration shouldBe NONE_EXCLUDED_CURATION
                curatedFinding should beNull()
                matchingPathExcludes should containExactly(TEST_EXCLUDE)
            }

            result should containLicensesExactly("Apache-2.0", "ISC", "MIT", "Zlib")
            result.effectiveLicense(LicenseView.ALL) shouldBe
                "Apache-2.0 AND ISC AND MIT AND (MIT OR Apache-2.0) AND Zlib".toSpdx()
        }

        "contain the matching path excludes of a finding" {
            with(result.licenseFinding(EXCLUDED)) {
                outcome shouldBe Outcome.UNCHANGED
                matchingPathExcludes should containExactly(TEST_EXCLUDE)
            }
        }

        "distinguish findings at the same location with different licenses" {
            val sameLocation = result.resolvedFindings.first().licenses.filter {
                it.originalFinding.location == SAME_LOCATION_1.location
            }

            sameLocation.map { it.curatedFinding } should containExactlyInAnyOrder(SAME_LOCATION_1, SAME_LOCATION_2)
        }

        "distinguish a finding curated to a license from a finding detected with that license at the same location" {
            with(result.licenseFinding(CURATED_TO_DETECTED)) {
                outcome shouldBe Outcome.CURATED
                appliedCuration shouldBe EQUAL_CURATION
                curatedFinding shouldBe DETECTED_AS_CURATED
            }

            with(result.licenseFinding(DETECTED_AS_CURATED)) {
                outcome shouldBe Outcome.UNCHANGED
                appliedCuration should beNull()
                curatedFinding shouldBe DETECTED_AS_CURATED
            }
        }

        "contain the curated license findings of matched copyrights" {
            with(result.copyrightMatch(COPYRIGHT_MATCHED)) {
                isGarbage shouldBe false
                isUnmatched shouldBe false
                matchedLicenseFindings should containExactly(UNCHANGED)
            }

            result.copyrightMatch(COPYRIGHT_MERGED).matchedLicenseFindings should
                containExactly(result.licenseFinding(MERGED_1).curatedFinding)
            result.copyrightMatch(COPYRIGHT_SAME_LOCATION).matchedLicenseFindings should
                containExactlyInAnyOrder(SAME_LOCATION_1, SAME_LOCATION_2)
            result.copyrightMatch(ARTIFACT_COPYRIGHT_MATCHED).matchedLicenseFindings should
                containExactly(ARTIFACT_LICENSE)
        }

        "contain copyrights matched through a root license file" {
            result.copyrightMatch(COPYRIGHT_ROOT).matchedLicenseFindings should containExactly(ROOT_LICENSE)

            // The license finding in the same file was removed, so the copyright is matched to the root license.
            result.copyrightMatch(COPYRIGHT_REMOVED).matchedLicenseFindings should containExactly(ROOT_LICENSE)
        }

        "contain unmatched copyrights" {
            with(result.copyrightMatch(ARTIFACT_COPYRIGHT_UNMATCHED)) {
                isGarbage shouldBe false
                isUnmatched shouldBe true
                matchedLicenseFindings should beEmpty()
                matchingPathExcludes should beEmpty()
            }

            with(result.copyrightMatch(ARTIFACT_COPYRIGHT_UNMATCHED_EXCLUDED)) {
                isUnmatched shouldBe true
                matchingPathExcludes should containExactly(DOCS_EXCLUDE)
            }
        }

        "contain copyright garbage without matched license findings" {
            with(result.copyrightMatch(COPYRIGHT_GARBAGE_FINDING)) {
                isGarbage shouldBe true
                isUnmatched shouldBe false
                matchedLicenseFindings should beEmpty()
                matchingPathExcludes should beEmpty()
            }

            with(result.copyrightMatch(COPYRIGHT_GARBAGE_EXCLUDED)) {
                isGarbage shouldBe true
                matchedLicenseFindings should beEmpty()
                matchingPathExcludes should containExactly(TEST_EXCLUDE)
            }

            result.copyrightMatch(ARTIFACT_COPYRIGHT_GARBAGE).isGarbage shouldBe true
        }

        "contain the matching path excludes of a matched copyright" {
            with(result.copyrightMatch(COPYRIGHT_EXCLUDED)) {
                matchedLicenseFindings should containExactly(EXCLUDED)
                matchingPathExcludes should containExactly(TEST_EXCLUDE)
            }
        }

        "keep the findings of multiple findings with the same provenance separate" {
            val otherFindings = ARTIFACT_FINDINGS.copy(provenance = REPOSITORY_PROVENANCE)
            val resolvedFindings = resolve(REPOSITORY_FINDINGS, otherFindings).resolvedFindings

            resolvedFindings shouldHaveSize 2
            resolvedFindings.first().toMatcherResults() shouldBe REPOSITORY_FINDINGS.applyMatchers(COPYRIGHT_GARBAGE)
            resolvedFindings.last().toMatcherResults() shouldBe otherFindings.applyMatchers(COPYRIGHT_GARBAGE)
        }

        "contain locations relative to the provenance and match path excludes with the relative findings path" {
            val licenseFinding = LicenseFinding("MIT", TextLocation("test/a.c", 1))
            val removedFinding = LicenseFinding("GPL-2.0-only", TextLocation("test/b.c", 1))
            val copyrightFinding = CopyrightFinding("Copyright (C) 2022 Holder", TextLocation("test/a.c", 1))
            val curation = NONE_CURATION.copy(path = "sub/test/b.c")
            val pathExclude = PathExclude("sub/test/**", PathExcludeReason.TEST_OF)

            val findings = Findings(
                provenance = REPOSITORY_PROVENANCE,
                licenses = setOf(licenseFinding, removedFinding),
                copyrights = setOf(copyrightFinding),
                licenseFindingCurations = listOf(curation),
                pathExcludes = listOf(pathExclude),
                relativeFindingsPath = "sub"
            )

            val resolved = resolve(findings).resolvedFindings.single()

            resolved.relativeFindingsPath shouldBe "sub"
            resolved.toMatcherResults() shouldBe findings.applyMatchers(COPYRIGHT_GARBAGE)
            resolved.licenses should containExactlyInAnyOrder(
                ResolvedLicenseFinding(licenseFinding, null, licenseFinding, listOf(pathExclude)),
                ResolvedLicenseFinding(removedFinding, curation, null, listOf(pathExclude))
            )
            resolved.copyrights should containExactly(
                ResolvedCopyrightMatch(copyrightFinding, false, setOf(licenseFinding), listOf(pathExclude))
            )
        }

        "be kept unchanged by the filter functions" {
            val choices = listOf(SpdxLicenseChoice("MIT OR Apache-2.0".toSpdx(), "MIT".toSpdx()))

            result.filterExcluded().resolvedFindings shouldBe result.resolvedFindings
            result.filter(LicenseView.ONLY_DECLARED).resolvedFindings shouldBe result.resolvedFindings
            result.applyChoices(choices).resolvedFindings shouldBe result.resolvedFindings
        }
    }
})

/**
 * The combined results of [FindingCurationMatcher.applyAll], [FindingsMatcher.match] and [PathExclude.matches] for a
 * single [Findings], in a form that does not depend on the order of the findings.
 */
private data class MatcherResults(
    /** The original findings and their curations, by curated finding. Empty if the finding is not curated. */
    val curationResults: Map<LicenseFinding?, Set<Pair<LicenseFinding, LicenseFindingCuration>>>,

    /** The matched copyright findings by curated license finding, for license findings with matched copyrights. */
    val matchedFindings: Map<LicenseFinding, Set<CopyrightFinding>>,

    val unmatchedCopyrights: Set<CopyrightFinding>,
    val copyrightGarbage: Set<CopyrightFinding>,

    /** The matching path excludes by original license finding. */
    val licensePathExcludes: Map<LicenseFinding, List<PathExclude>>,

    /** The matching path excludes by original copyright finding. */
    val copyrightPathExcludes: Map<CopyrightFinding, List<PathExclude>>
)

/** Create the [MatcherResults] by using the building blocks of ORT directly. */
private fun Findings.applyMatchers(copyrightGarbage: Set<String>): MatcherResults {
    val curationResults = FindingCurationMatcher().applyAll(licenses, licenseFindingCurations, relativeFindingsPath)
    val curatedFindings = curationResults.mapNotNullTo(mutableSetOf()) { it.curatedFinding }
    val [garbage, nonGarbage] = copyrights.partition { it.statement in copyrightGarbage }
    val matchResult = FindingsMatcher().match(curatedFindings, nonGarbage.toSet())

    fun TextLocation.matchingPathExcludes() = pathExcludes.filter { it.matches(prependedPath(relativeFindingsPath)) }

    return MatcherResults(
        curationResults = curationResults.associate { it.curatedFinding to it.originalFindings.toSet() },
        matchedFindings = matchResult.matchedFindings.filterValues { it.isNotEmpty() },
        unmatchedCopyrights = matchResult.unmatchedCopyrights,
        copyrightGarbage = garbage.toSet(),
        licensePathExcludes = licenses.associateWith { it.location.matchingPathExcludes() },
        copyrightPathExcludes = copyrights.associateWith { it.location.matchingPathExcludes() }
    )
}

/** Reconstruct the [MatcherResults] only from the properties of [ResolvedFindings]. */
private fun ResolvedFindings.toMatcherResults(): MatcherResults {
    val matchedFindings = mutableMapOf<LicenseFinding, MutableSet<CopyrightFinding>>()
    copyrights.forEach { copyright ->
        copyright.matchedLicenseFindings.forEach { licenseFinding ->
            matchedFindings.getOrPut(licenseFinding) { mutableSetOf() } += copyright.finding
        }
    }

    return MatcherResults(
        curationResults = licenses.groupBy { it.curatedFinding }.mapValues { (_, resolvedFindings) ->
            resolvedFindings.mapNotNullTo(mutableSetOf()) { resolvedFinding ->
                resolvedFinding.appliedCuration?.let { resolvedFinding.originalFinding to it }
            }
        },
        matchedFindings = matchedFindings,
        unmatchedCopyrights = copyrights.filter { it.isUnmatched }.mapTo(mutableSetOf()) { it.finding },
        copyrightGarbage = copyrights.filter { it.isGarbage }.mapTo(mutableSetOf()) { it.finding },
        licensePathExcludes = licenses.associate { it.originalFinding to it.matchingPathExcludes },
        copyrightPathExcludes = copyrights.associate { it.finding to it.matchingPathExcludes }
    )
}

private fun resolve(vararg findings: Findings): ResolvedLicenseInfo {
    val licenseInfo = LicenseInfo(
        id = ID,
        declaredLicenseInfo = DeclaredLicenseInfo(
            authors = emptySet(),
            licenses = emptySet(),
            processed = DeclaredLicenseProcessor.process(emptySet()),
            appliedCurations = emptyList()
        ),
        detectedLicenseInfo = DetectedLicenseInfo(findings.asList()),
        concludedLicenseInfo = ConcludedLicenseInfo(concludedLicense = null, appliedCurations = emptyList())
    )

    val resolver = LicenseInfoResolver(
        provider = SimpleLicenseInfoProvider(listOf(licenseInfo)),
        copyrightGarbage = CopyrightGarbage(COPYRIGHT_GARBAGE),
        addAuthorsToCopyrights = false,
        archiver = null
    )

    return resolver.resolveLicenseInfo(ID)
}

private fun ResolvedLicenseInfo.licenseFinding(originalFinding: LicenseFinding): ResolvedLicenseFinding =
    resolvedFindings.flatMap { it.licenses }.single { it.originalFinding == originalFinding }

private fun ResolvedLicenseInfo.copyrightMatch(finding: CopyrightFinding): ResolvedCopyrightMatch =
    resolvedFindings.flatMap { it.copyrights }.single { it.finding == finding }
