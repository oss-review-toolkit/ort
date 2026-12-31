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

package org.ossreviewtoolkit.plugins.packagemanagers.node.npm

import io.kotest.core.spec.style.WordSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject

import java.io.File

import org.ossreviewtoolkit.model.Severity
import org.ossreviewtoolkit.model.config.AnalyzerConfiguration
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.Includes
import org.ossreviewtoolkit.utils.common.ProcessCapture

class NpmTest : WordSpec({
    "NPM command output" should {
        "be parsed correctly" {
            val workingDir = tempdir()
            val definitionFileSrc = File("src/test/assets/test-package-no-deps.json")
            val definitionFile = workingDir.resolve("package.json")
            definitionFileSrc.copyTo(definitionFile)

            val errorFile = File("src/test/assets/npm-err.txt")
            val errorText = errorFile.readText()

            mockkObject(NpmCommand)
            try {
                val npm = NpmFactory.create(legacyPeerDeps = true)
                val environment = mapOf("ORT_TEST_VARIABLE" to "given")

                val process = mockk<ProcessCapture>()
                every { process.isError } returns true
                every { process.stdout } returns ""
                every { process.stderr } returns errorText
                every {
                    NpmCommand.DEFAULT.run(
                        "install", *anyVararg(),
                        workingDir = workingDir,
                        environment = environment
                    )
                } returns process
                every { NpmCommand.DEFAULT.checkVersion(environment = environment) } just runs

                val results = npm.resolveDependencies(
                    workingDir,
                    definitionFile,
                    Excludes.EMPTY,
                    Includes.EMPTY,
                    AnalyzerConfiguration(allowDynamicVersions = true),
                    emptyMap(),
                    environment
                )

                results shouldHaveSize 1

                with(results[0]) {
                    packages should beEmpty()
                    issues shouldHaveSize 1
                    issues[0].severity shouldBe Severity.ERROR
                }
            } finally {
                unmockkObject(NpmCommand)
            }
        }
    }

    "groupLines()" should {
        "remove common prefixes from NPM warnings" {
            val output = """
                npm warn old lockfile
                npm warn old lockfile The npm-shrinkwrap.json file was created with an old version of npm,
                npm warn old lockfile so supplemental metadata must be fetched from the registry.
                npm warn old lockfile
                npm warn old lockfile This is a one-time fix-up, please be patient...
                npm warn old lockfile
                npm warn deprecated coffee-script@1.12.7: CoffeeScript on NPM has moved to "coffeescript" (no hyphen)
            """.trimIndent()

            output.lines().groupLines("npm warn ") shouldBe listOf(
                "The npm-shrinkwrap.json file was created with an old version of npm, so supplemental metadata must " +
                    "be fetched from the registry. This is a one-time fix-up, please be patient...",
                "deprecated coffee-script@1.12.7: CoffeeScript on NPM has moved to \"coffeescript\" (no hyphen)"
            )
        }

        "treat a single block of errors as one issue" {
            val output = """
                npm ERR! code EEXIST
                npm ERR! syscall mkdir
                npm ERR! path G:\Git\lsp-sample\node_modules.staging
                npm ERR! errno -4075
                npm ERR! EEXIST: file already exists, mkdir 'G:\Git\lsp-sample\node_modules.staging'
                npm ERR! File exists: G:\Git\lsp-sample\node_modules.staging
                npm ERR! Remove the existing file and try again, or run npm
                npm ERR! with --force to overwrite files recklessly.
            """.trimIndent()

            output.lines().groupLines("npm ERR! ") shouldBe listOf(
                """EEXIST: file already exists, mkdir 'G:\Git\lsp-sample\node_modules.staging' """ +
                    """File exists: G:\Git\lsp-sample\node_modules.staging """ +
                    """Remove the existing file and try again, or run npm """ +
                    """with --force to overwrite files recklessly."""
            )
        }

        "treat a single block of login error messages as one issue" {
            val output = """
                npm error code E401
                npm error Incorrect or missing password.
                npm error If you were trying to login, change your password, create an
                npm error authentication token or enable two-factor authentication then
                npm error that means you likely typed your password in incorrectly.
                npm error Please try again, or recover your password at:
                npm error   https://www.npmjs.com/forgot
                npm error
                npm error If you were doing some other operation then your saved credentials are
                npm error probably out of date. To correct this please try logging in again with:
                npm error   npm login
            """.trimIndent()

            output.lines().groupLines("npm error ") shouldBe listOf(
                "Incorrect or missing password. " +
                    "If you were trying to login, change your password, create an " +
                    "authentication token or enable two-factor authentication then " +
                    "that means you likely typed your password in incorrectly. " +
                    "Please try again, or recover your password at: " +
                    "https://www.npmjs.com/forgot " +
                    "If you were doing some other operation then your saved credentials are " +
                    "probably out of date. To correct this please try logging in again with: " +
                    "npm login"
            )
        }
    }
})
