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

import org.ossreviewtoolkit.model.CopyrightFinding
import org.ossreviewtoolkit.model.LicenseFinding
import org.ossreviewtoolkit.model.Provenance
import org.ossreviewtoolkit.model.config.CopyrightGarbage
import org.ossreviewtoolkit.model.config.LicenseFindingCuration
import org.ossreviewtoolkit.model.config.PathExclude
import org.ossreviewtoolkit.model.utils.FindingsMatcher
import org.ossreviewtoolkit.utils.spdx.SpdxConstants

/**
 * The result of resolving a single [Findings] object, documenting for each detected license and copyright finding
 * what happened to it when the [LicenseFindingCuration]s, the [CopyrightGarbage], the [PathExclude]s, and the
 * [FindingsMatcher] were applied. In contrast to [ResolvedLicenseInfo.licenses], this is a complete view on the
 * detected findings: It contains every finding exactly once, including the license findings that were removed by a
 * curation, and it keeps the license expressions of the findings as a whole instead of splitting them into single
 * licenses.
 *
 * The paths of all finding locations are relative to the root of the [provenance]. They do not include the
 * [relativeFindingsPath]. However, [LicenseFindingCuration]s and [PathExclude]s were matched against the paths with the
 * [relativeFindingsPath] prepended.
 */
data class ResolvedFindings(
    /** The root [Provenance] of the scanned source code, see [Findings.provenance]. */
    val provenance: Provenance,

    /**
     * The root path of the finding locations relative to the paths used in [LicenseFindingCuration]s and
     * [PathExclude]s, see [Findings.relativeFindingsPath]. An empty string if both use the same root path.
     */
    val relativeFindingsPath: String,

    /** The resolved license findings, exactly one for each of the original [license findings][Findings.licenses]. */
    val licenses: List<ResolvedLicenseFinding>,

    /**
     * The resolved copyright findings, exactly one for each of the original
     * [copyright findings][Findings.copyrights].
     */
    val copyrights: List<ResolvedCopyrightMatch>
)

/** A detected license finding and what happened to it when the [LicenseFindingCuration]s were applied. */
data class ResolvedLicenseFinding(
    /** The license finding as it was detected. */
    val originalFinding: LicenseFinding,

    /**
     * The [LicenseFindingCuration] that was applied to the [originalFinding], or null if none was applied. If multiple
     * curations match a finding, only the first one is applied.
     */
    val appliedCuration: LicenseFindingCuration?,

    /**
     * The license finding after the [appliedCuration] was applied, with the whole curated license expression. This is
     * equal to the [originalFinding] if no curation was applied, and null if the finding was removed because the
     * [concluded license][LicenseFindingCuration.concludedLicense] of the [appliedCuration] is [SpdxConstants.NONE].
     *
     * Multiple [ResolvedLicenseFinding]s of the same [ResolvedFindings] can have equal curated findings. This is the
     * case if a curation maps multiple original findings at the same location to the same license, or if the curated
     * finding of one original finding is equal to another original finding which was detected as is. Such findings
     * are a single finding for all further processing, for example when matching copyrights.
     */
    val curatedFinding: LicenseFinding?,

    /**
     * All [PathExclude]s matching the location of the finding. Curations do not change the location, so this applies
     * to the [originalFinding] and the [curatedFinding] alike, and it is also set for removed findings.
     */
    val matchingPathExcludes: List<PathExclude>
) {
    /** The outcome of applying the [LicenseFindingCuration]s to a license finding. */
    enum class Outcome {
        /** No curation was applied to the finding. */
        UNCHANGED,

        /**
         * A curation was applied to the finding. This is also the outcome if the curated license is equal to the
         * detected license.
         */
        CURATED,

        /** A curation with the concluded license [SpdxConstants.NONE] was applied which removed the finding. */
        REMOVED
    }

    init {
        require(appliedCuration != null || curatedFinding == originalFinding) {
            "Without an applied curation the curated finding must be equal to the original finding."
        }
    }

    /** The [Outcome] of applying the [LicenseFindingCuration]s to the [originalFinding]. */
    val outcome: Outcome
        get() = when {
            appliedCuration == null -> Outcome.UNCHANGED
            curatedFinding == null -> Outcome.REMOVED
            else -> Outcome.CURATED
        }
}

/**
 * A detected copyright finding and the license findings it was matched to. A copyright finding is either
 * [copyright garbage][isGarbage], or matched to [at least one license finding][matchedLicenseFindings], or
 * [unmatched][isUnmatched].
 */
data class ResolvedCopyrightMatch(
    /** The copyright finding as it was detected. */
    val finding: CopyrightFinding,

    /**
     * True if the statement of the [finding] is contained in the [CopyrightGarbage]. Copyright garbage is removed
     * before copyright findings are matched to license findings, so it has no [matchedLicenseFindings].
     */
    val isGarbage: Boolean,

    /**
     * The [curated license findings][ResolvedLicenseFinding.curatedFinding] this copyright finding was matched to by
     * the [FindingsMatcher]. These are either license findings located nearby in the same file, or the findings in
     * the applicable root license files. Empty if the finding is [copyright garbage][isGarbage] or
     * [unmatched][isUnmatched].
     */
    val matchedLicenseFindings: Set<LicenseFinding>,

    /** All [PathExclude]s matching the location of the [finding], independently of whether it is matched. */
    val matchingPathExcludes: List<PathExclude>
) {
    init {
        require(!isGarbage || matchedLicenseFindings.isEmpty()) {
            "Copyright garbage must not be matched to license findings."
        }
    }

    /** True if the [finding] is not [copyright garbage][isGarbage] but could not be matched to a license finding. */
    val isUnmatched: Boolean
        get() = !isGarbage && matchedLicenseFindings.isEmpty()
}
