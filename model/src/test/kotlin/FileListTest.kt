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

package org.ossreviewtoolkit.model

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.WordSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.containExactlyInAnyOrder
import io.kotest.matchers.should

import org.ossreviewtoolkit.model.FileList.Entry

class FileListTest : WordSpec({
    "plus()" should {
        "keep the SHA-1-GIT when merging with an entry created by an older ORT version" {
            val old = FileList(PROVENANCE, setOf(Entry("a", SHA1_A), Entry("b", SHA1_B)))
            val new = FileList(PROVENANCE, setOf(Entry("a", SHA1_A, SHA1GIT_A)))

            listOf(old + new, new + old).forAll { merged ->
                merged.files should containExactlyInAnyOrder(Entry("a", SHA1_A, SHA1GIT_A), Entry("b", SHA1_B))
            }
        }

        "keep equal checksums when merging entries for the same path" {
            val fileList = FileList(PROVENANCE, setOf(Entry("a", SHA1_A, SHA1GIT_A)))

            (fileList + fileList.copy()).files should containExactlyInAnyOrder(Entry("a", SHA1_A, SHA1GIT_A))
        }

        "fail for conflicting SHA-1 checksums" {
            val fileList = FileList(PROVENANCE, setOf(Entry("a", SHA1_A)))
            val other = FileList(PROVENANCE, setOf(Entry("a", SHA1_B)))

            shouldThrow<IllegalArgumentException> {
                fileList + other
            }
        }

        "fail for conflicting SHA-1-GIT checksums" {
            val fileList = FileList(PROVENANCE, setOf(Entry("a", SHA1_A, SHA1GIT_A)))
            val other = FileList(PROVENANCE, setOf(Entry("a", SHA1_A, SHA1GIT_B)))

            shouldThrow<IllegalArgumentException> {
                fileList + other
            }
        }
    }
})

private val PROVENANCE = ArtifactProvenance(RemoteArtifact.EMPTY)

private const val SHA1_A = "1111111111111111111111111111111111111111"
private const val SHA1_B = "2222222222222222222222222222222222222222"
private const val SHA1GIT_A = "3333333333333333333333333333333333333333"
private const val SHA1GIT_B = "4444444444444444444444444444444444444444"
