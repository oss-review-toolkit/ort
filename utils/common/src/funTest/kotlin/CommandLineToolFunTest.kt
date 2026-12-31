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

package org.ossreviewtoolkit.utils.common

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.core.annotation.Tags
import io.kotest.core.spec.style.StringSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.shouldBe

import java.io.File

@Tags("RequiresExternalTool")
class CommandLineToolFunTest : StringSpec({
    "A tool that is only in the given PATH should be found and run" {
        val versionVariable = if (Os.isWindows) "%TOOL_VERSION%-%NO_COLOR%" else "\$TOOL_VERSION-\$NO_COLOR"
        val toolDir = tempdir().apply { createScript("ort-test-tool", "echo $versionVariable") }
        val env = mapOf(
            "PATH" to "$toolDir${File.pathSeparator}${Os.env["PATH"]}",
            "TOOL_VERSION" to "1.2.3"
        )

        TestTool.isInPath() shouldBe false
        TestTool.isInPath(env) shouldBe true
        TestTool.getVersion(environment = env) shouldBe "1.2.3-1"
        shouldNotThrowAny { TestTool.checkVersion(environment = env) }
    }
})

private object TestTool : CommandLineTool {
    override fun command(workingDir: File?) = "ort-test-tool"
}
