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

package org.ossreviewtoolkit.detekt

import dev.detekt.api.modifiedText
import dev.detekt.test.TestConfig
import dev.detekt.test.lint
import dev.detekt.test.utils.compileContentForTest

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.haveSize
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

class OrtImportOrderTest : WordSpec({
    // Construct the rules before any file is compiled, which initializes the IntelliJ application. For this to cover
    // the initialization order, this spec must run in its own JVM, see the test task configuration.
    val rule = OrtImportOrder(TestConfig("autoCorrect" to false))
    val correctingRule = OrtImportOrder(TestConfig("autoCorrect" to true))

    "OrtImportOrder rule" should {
        "succeed if the order is correct" {
            val findings = rule.lint(
                // language=Kotlin
                """
                import java.io.File
                import java.time.Instant
                
                import kotlinx.coroutines.CoroutineScope
                import kotlinx.coroutines.Dispatchers
                import kotlinx.coroutines.flow.MutableStateFlow
                import kotlinx.coroutines.flow.StateFlow
                import kotlinx.coroutines.flow.asStateFlow
                import kotlinx.coroutines.flow.first
                import kotlinx.coroutines.launch
                import kotlinx.coroutines.sync.Mutex
                import kotlinx.coroutines.withContext
                
                import org.apache.logging.log4j.kotlin.logger
                
                import org.ossreviewtoolkit.analyzer.PackageManager.Companion.excludes
                import org.ossreviewtoolkit.analyzer.managers.Unmanaged
                import org.ossreviewtoolkit.downloader.VersionControlSystem
                import org.ossreviewtoolkit.model.AnalyzerResult
                import org.ossreviewtoolkit.model.AnalyzerRun
                import org.ossreviewtoolkit.model.utils.PackageCurationProvider
                import org.ossreviewtoolkit.model.yamlMapper
                import org.ossreviewtoolkit.utils.common.CommandLineTool
                import org.ossreviewtoolkit.utils.common.VCS_DIRECTORIES
                import org.ossreviewtoolkit.utils.ort.Environment                
                """.trimIndent()
            )

            findings should beEmpty()
        }

        "fail if imports are not sorted alphabetically" {
            val findings = rule.lint(
                // language=Kotlin
                """
                import java.time.Instant
                import java.io.File
                """.trimIndent()
            )

            findings should haveSize(1)
        }

        "fail if an empty line between different top-level packages is missing" {
            val findings = rule.lint(
                // language=Kotlin
                """
                import java.time.Instant
                import kotlinx.coroutines.CoroutineScope

                class B
                """.trimIndent()
            )

            findings should haveSize(1)
        }

        "auto-correct the order of imports in multiple files" {
            val files = listOf(
                compileContentForTest(
                    // language=Kotlin
                    """
                    import java.time.Instant
                    import java.io.File

                    class A
                    """.trimIndent()
                ),
                compileContentForTest(
                    // language=Kotlin
                    """
                    import kotlinx.coroutines.CoroutineScope
                    import java.io.File

                    class B
                    """.trimIndent()
                )
            )

            // The second file covers the extension point already having been registered.
            files.forEach { correctingRule.lint(it) should haveSize(1) }

            files.map { it.modifiedText } shouldBe listOf(
                """
                import java.io.File
                import java.time.Instant

                class A
                """.trimIndent(),
                """
                import java.io.File

                import kotlinx.coroutines.CoroutineScope

                class B
                """.trimIndent()
            )
        }
    }
})
