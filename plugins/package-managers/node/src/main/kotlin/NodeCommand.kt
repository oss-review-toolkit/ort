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

import java.io.File
import java.util.concurrent.ConcurrentHashMap

import org.ossreviewtoolkit.utils.common.CommandLineTool
import org.ossreviewtoolkit.utils.common.Os

import org.semver4j.Semver

internal object NodeCommand : CommandLineTool {
    private val useSystemCaOptionForExecutable = ConcurrentHashMap<File, Boolean>()

    /**
     * Return a flag whether the given [version] of Node.js supports the `--use-system-ca` option. This is the case
     * for newer versions only. This function is used when constructing the environment for some package manager
     * command executions.
     */
    fun hasUseSystemCaOption(version: String): Boolean =
        // As of Node 23.8.0, there is support to use trusted CA certificates present in the system store.
        Semver(version).isGreaterThanOrEqualTo("23.8.0")

    /**
     * Return a flag whether the version of Node.js that is found with the given [environment] supports the
     * `--use-system-ca` option. The version is determined only once per Node.js executable.
     */
    fun hasUseSystemCaOption(environment: Map<String, String>): Boolean {
        val executable = Os.getPathFromEnvironment(command(), environment)
            ?: return hasUseSystemCaOption(getVersion(environment = environment))

        return useSystemCaOptionForExecutable.computeIfAbsent(executable) {
            hasUseSystemCaOption(getVersion(environment = environment))
        }
    }

    override fun command(workingDir: File?) = "node"

    override fun transformVersion(output: String) = output.removePrefix("v").trimEnd()
}
