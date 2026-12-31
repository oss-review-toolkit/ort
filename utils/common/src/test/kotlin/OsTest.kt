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

package org.ossreviewtoolkit.utils.common

import io.kotest.core.spec.style.WordSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.file.aFile
import io.kotest.matchers.nulls.beNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import java.io.File

import org.ossreviewtoolkit.utils.common.Os.getPathFromEnvironment

class OsTest : WordSpec({
    "getPathFromEnvironment()" should {
        "return the path to system executables on Windows".config(enabled = Os.isWindows) {
            getPathFromEnvironment("winver") shouldNotBeNull {
                this shouldBe aFile()
                name shouldBe "winver.exe"
            }

            getPathFromEnvironment("winver.exe") shouldNotBeNull {
                this shouldBe aFile()
                name shouldBe "winver.exe"
            }
        }

        "return null for special names on Windows".config(enabled = Os.isWindows) {
            getPathFromEnvironment("") should beNull()
            getPathFromEnvironment("*") should beNull()
            getPathFromEnvironment("nul") should beNull()
        }

        "return the path to system executables on non-Windows".config(enabled = !Os.isWindows) {
            getPathFromEnvironment("chown") shouldNotBeNull {
                this shouldBe aFile()
                name shouldBe "chown"
            }

            getPathFromEnvironment("env") shouldNotBeNull {
                this shouldBe aFile()
                name shouldBe "env"
            }
        }

        "return null for special names on non-Windows".config(enabled = !Os.isWindows) {
            getPathFromEnvironment("") should beNull()
            getPathFromEnvironment("/") should beNull()
        }

        "find an executable that is only in the given PATH" {
            val toolDir = tempdir()
            val tool = toolDir / if (Os.isWindows) "ort-test-tool.cmd" else "ort-test-tool"
            tool.createNewFile()

            getPathFromEnvironment("ort-test-tool") should beNull()
            getPathFromEnvironment("ort-test-tool", mapOf("PATH" to toolDir.path)) shouldBe tool
        }

        "find the given PATH independently of its case on Windows".config(enabled = Os.isWindows) {
            val toolDir = tempdir()
            val tool = toolDir.resolve("ort-test-tool.cmd").apply { createNewFile() }

            getPathFromEnvironment("ort-test-tool", mapOf("Path" to toolDir.path)) shouldBe tool
        }
    }

    "getVariable()" should {
        "prefer the given environment over the system" {
            Os.getVariable("PATH", mapOf("PATH" to "given")) shouldBe "given"
            Os.getVariable("PATH", mapOf("OTHER" to "given")) shouldBe Os.env["PATH"]
        }
    }

    "overlayEnvironment()" should {
        "add and replace variables but keep others" {
            val base = mutableMapOf("A" to "base", "B" to "base")

            Os.overlayEnvironment(mapOf("B" to "given", "C" to "given"), base) shouldBe
                mapOf("A" to "base", "B" to "given", "C" to "given")
        }

        "use the system environment by default without modifying it" {
            val env = Os.env.toMap()

            Os.overlayEnvironment(mapOf("ORT_TEST_VARIABLE" to "given")) shouldBe env + ("ORT_TEST_VARIABLE" to "given")
            Os.env.toMap() shouldBe env
        }

        "keep a single variable per name on Windows".config(enabled = Os.isWindows) {
            Os.overlayEnvironment(mapOf("PATH" to "given"), mutableMapOf("Path" to "base")) shouldBe
                mapOf("PATH" to "given")
        }
    }

    "getUserHomeDirectory()" should {
        "prefer the given environment over the system" {
            val (name, otherName) = if (Os.isWindows) "USERPROFILE" to "HOME" else "HOME" to "USERPROFILE"

            Os.getUserHomeDirectory(mapOf(otherName to "other", name to "given")) shouldBe File("given")
            Os.getUserHomeDirectory(mapOf(otherName to "other")) shouldBe Os.userHomeDirectory
            Os.getUserHomeDirectory(emptyMap()) shouldBe Os.userHomeDirectory
        }
    }
})
