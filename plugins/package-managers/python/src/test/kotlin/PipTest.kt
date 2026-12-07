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

package org.ossreviewtoolkit.plugins.packagemanagers.python

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.shouldBe

class PipTest : WordSpec({
    val supportedVersions = listOf("2.7", "3.6", "3.7", "3.8", "3.9", "3.10", "3.11", "3.12", "3.13", "3.14")

    "capPythonVersion()" should {
        "return a supported version unchanged" {
            capPythonVersion("3.11", supportedVersions) shouldBe "3.11"
            capPythonVersion("3.14.2", supportedVersions) shouldBe "3.14.2"
        }

        "return the highest supported version for a newer version" {
            capPythonVersion("3.15", supportedVersions) shouldBe "3.14"
            capPythonVersion("3.15.0", supportedVersions) shouldBe "3.14"
            capPythonVersion("3.15t", supportedVersions) shouldBe "3.14"
            capPythonVersion("3.15.0a1", supportedVersions) shouldBe "3.14"
            capPythonVersion("4.0", supportedVersions) shouldBe "3.14"
        }

        "return an older unsupported version unchanged" {
            capPythonVersion("3.5", supportedVersions) shouldBe "3.5"
        }

        "return the version unchanged if the supported versions are unknown" {
            capPythonVersion("3.15", emptyList()) shouldBe "3.15"
        }
    }
})
