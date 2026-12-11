/*
 * Copyright (C) 2023 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.model

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.annotation.JsonSerialize

import org.ossreviewtoolkit.model.utils.FileListEntrySortedSetConverter
import org.ossreviewtoolkit.utils.common.getDuplicates

/** The file info for files contained in [provenance]. */
data class FileList(
    /** The provenance this file list corresponds to. */
    val provenance: KnownProvenance,

    /**
     * The files contained in [provenance], excluding directories which are certainly irrelevant, like e.g. the `.git`
     * directory.
     */
    @JsonSerialize(converter = FileListEntrySortedSetConverter::class)
    val files: Set<Entry>
) {
    data class Entry(
        /** The path of the file relative to the root of the provenance corresponding to the enclosing [FileList]. */
        val path: String,

        /** The SHA-1 checksum of the file, consisting of 40 lowercase hexadecimal digits. */
        val sha1: String,

        /**
         * The [SHA-1-GIT][HashAlgorithm.SHA1GIT] checksum of the file, consisting of 40 lowercase hexadecimal digits,
         * or null if it was not calculated, like for file lists created by older ORT versions.
         */
        @JsonInclude(JsonInclude.Include.NON_NULL)
        val sha1git: String? = null
    ) {
        init {
            require(path.isNotBlank()) { "The path must not be blank." }
            require(sha1.isNotBlank()) { "The SHA-1 must not be blank." }
            require(sha1git?.isNotBlank() != false) { "The SHA-1-GIT must not be blank." }
        }
    }

    init {
        files.getDuplicates { it.path }.keys.let { duplicateFilePaths ->
            require(duplicateFilePaths.isEmpty()) {
                "Found duplicate file paths which is not allowed: ${duplicateFilePaths.joinToString()}."
            }
        }
    }

    /**
     * Merge this [FileList] with the given [other] [FileList]. Entries with the same path are merged into one, keeping
     * a [SHA-1-GIT][Entry.sha1git] that is only present in one of them, like for file lists created by older ORT
     * versions.
     *
     * Both [FileList]s must have the same [provenance], and entries with the same path must not have conflicting
     * checksums, otherwise an [IllegalArgumentException] is thrown.
     */
    operator fun plus(other: FileList): FileList {
        require(provenance == other.provenance) {
            "Cannot merge FileLists with different provenance: $provenance != ${other.provenance}."
        }

        val mergedFiles = (files + other.files).groupBy { it.path }.mapTo(mutableSetOf()) { (path, entries) ->
            val sha1 = entries.mapTo(mutableSetOf()) { it.sha1 }.singleOrNull()
            val sha1git = entries.mapNotNullTo(mutableSetOf()) { it.sha1git }

            require(sha1 != null && sha1git.size <= 1) {
                "Cannot merge FileLists with conflicting checksums for path '$path': ${entries.joinToString()}."
            }

            Entry(path, sha1, sha1git.singleOrNull())
        }

        return FileList(provenance, mergedFiles)
    }
}
