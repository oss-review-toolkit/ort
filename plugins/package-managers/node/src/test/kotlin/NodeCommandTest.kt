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

package org.ossreviewtoolkit.plugins.packagemanagers.node

import io.kotest.core.spec.style.WordSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.shouldBe

import java.io.File

import org.ossreviewtoolkit.plugins.packagemanagers.node.npm.NpmCommand
import org.ossreviewtoolkit.utils.common.Os

class NodeCommandTest : WordSpec({
    "hasUseSystemCaOption()" should {
        "answer for the Node.js executable in the PATH of the given environment" {
            val oldNode = mapOf("PATH" to tempdir().apply { createNodeScript("v22.0.0") }.path)
            val newNode = mapOf("PATH" to tempdir().apply { createNodeScript("v24.0.0") }.path)

            NodeCommand.hasUseSystemCaOption(newNode) shouldBe true
            NodeCommand.hasUseSystemCaOption(oldNode) shouldBe false
            NodeCommand.hasUseSystemCaOption(newNode) shouldBe true

            NpmCommand.DEFAULT.hasUseSystemCaOption(newNode) shouldBe true
            NpmCommand.DEFAULT.hasUseSystemCaOption(oldNode) shouldBe false
        }
    }
})

/** Create a script that can be started as "node" via the PATH, and that prints the given [version]. */
private fun File.createNodeScript(version: String) {
    if (Os.isWindows) {
        resolve("node.cmd").writeText("@echo $version\r\n")
    } else {
        resolve("node").apply {
            writeText("#!/bin/sh\necho $version\n")
            setExecutable(true)
        }
    }
}
