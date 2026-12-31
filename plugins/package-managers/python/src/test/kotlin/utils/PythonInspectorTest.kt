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

package org.ossreviewtoolkit.plugins.packagemanagers.python.utils

import io.kotest.core.spec.style.WordSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.shouldContainExactly

import java.io.File

import org.ossreviewtoolkit.utils.common.Os

class PythonInspectorTest : WordSpec({
    "getSupportedPythonVersions()" should {
        "use the python-inspector in the PATH of the given environment" {
            val toolDir = tempdir().apply { createPythonInspectorScript("'x' is not one of '3.98', '3.99'.") }

            PythonInspector.getSupportedPythonVersions(mapOf("PATH" to toolDir.path)) shouldContainExactly
                listOf("3.98", "3.99")
        }
    }
})

/** Create a script that can be started as "python-inspector" via the PATH, and that fails with the given [error]. */
internal fun File.createPythonInspectorScript(error: String) {
    if (Os.isWindows) {
        resolve("python-inspector.cmd").writeText("@echo $error 1>&2\r\n@exit /b 2\r\n")
    } else {
        resolve("python-inspector").apply {
            writeText("#!/bin/sh\necho \"$error\" 1>&2\nexit 2\n")
            setExecutable(true)
        }
    }
}
