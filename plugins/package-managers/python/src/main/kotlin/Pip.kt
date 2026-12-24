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

package org.ossreviewtoolkit.plugins.packagemanagers.python

import java.io.File

import org.apache.logging.log4j.kotlin.logger

import org.ossreviewtoolkit.analyzer.PackageManager
import org.ossreviewtoolkit.analyzer.PackageManagerFactory
import org.ossreviewtoolkit.analyzer.PackageManagerResult
import org.ossreviewtoolkit.analyzer.ProjectResults
import org.ossreviewtoolkit.model.Issue
import org.ossreviewtoolkit.model.ProjectAnalyzerResult
import org.ossreviewtoolkit.model.Severity
import org.ossreviewtoolkit.model.config.AnalyzerConfiguration
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.Includes
import org.ossreviewtoolkit.model.createAndLogIssue
import org.ossreviewtoolkit.plugins.api.OrtPlugin
import org.ossreviewtoolkit.plugins.api.OrtPluginOption
import org.ossreviewtoolkit.plugins.api.PluginDescriptor
import org.ossreviewtoolkit.plugins.packagemanagers.python.utils.DEFAULT_PYTHON_VERSION
import org.ossreviewtoolkit.plugins.packagemanagers.python.utils.PythonInspector
import org.ossreviewtoolkit.plugins.packagemanagers.python.utils.deduplicate
import org.ossreviewtoolkit.plugins.packagemanagers.python.utils.toOrtPackages
import org.ossreviewtoolkit.plugins.packagemanagers.python.utils.toOrtProject
import org.ossreviewtoolkit.utils.common.collectMessages
import org.ossreviewtoolkit.utils.common.div
import org.ossreviewtoolkit.utils.common.safeDeleteRecursively
import org.ossreviewtoolkit.utils.ort.showStackTrace

import org.semver4j.Semver

private const val PROJECT_TYPE = "PIP"

@Suppress("EnumEntryNameCase", "EnumNaming")
enum class OperatingSystem {
    linux,
    macos,
    windows
}

data class PipConfig(
    /**
     * If "true", `python-inspector` resolves dependencies from setup.py files by executing them. This is a potential
     * security risk.
     */
    @OrtPluginOption(defaultValue = "true")
    val analyzeSetupPyInsecurely: Boolean,

    /** The name of the operating system to resolve dependencies for. One of "linux", "macos", or "windows". */
    @OrtPluginOption(defaultValue = "linux")
    val operatingSystem: OperatingSystem,

    /**
     * The Python version to resolve dependencies for. If not set, the version is detected from the environment and if
     * that fails, the default version is used.
     */
    val pythonVersion: String?
)

/**
 * The [PIP](https://pip.pypa.io/) package manager for Python. Also see
 * [install_requires vs requirements files](https://packaging.python.org/discussions/install-requires-vs-requirements/)
 * and [setup.py vs. requirements.txt](https://caremad.io/posts/2013/07/setup-vs-requirement/).
 */
@OrtPlugin(
    id = "PIP",
    displayName = "PIP",
    summary = "The PIP package manager for Python.",
    factory = PackageManagerFactory::class
)
class Pip internal constructor(
    override val descriptor: PluginDescriptor = PipFactory.descriptor,
    private val config: PipConfig,
    projectType: String
) : PackageManager(projectType) {
    constructor(descriptor: PluginDescriptor = PipFactory.descriptor, config: PipConfig) :
        this(descriptor, config, PROJECT_TYPE)

    override val globsForDefinitionFiles = listOf("*requirements*.txt", "setup.py")

    private lateinit var environment: Map<String, String>

    private val supportedPythonVersions by lazy {
        runCatching { PythonInspector.getSupportedPythonVersions(environment) }.getOrDefault(emptyList())
    }

    override fun resolveDependencies(
        analysisRoot: File,
        definitionFile: File,
        excludes: Excludes,
        includes: Includes,
        analyzerConfig: AnalyzerConfiguration,
        labels: Map<String, String>,
        environment: Map<String, String>
    ): List<ProjectAnalyzerResult> {
        // Set this first, as [supportedPythonVersions] would hide the failure if it was not set.
        this.environment = environment

        val issues = mutableListOf<Issue>()
        val definitionFilePath = definitionFile.relativeTo(analysisRoot).invariantSeparatorsPath

        val result = runPythonInspector(definitionFile, environment) {
            detectPythonVersion(definitionFile.parentFile)?.let { detectedVersion ->
                capPythonVersion(detectedVersion, supportedPythonVersions).also { pythonVersion ->
                    if (pythonVersion != detectedVersion) {
                        issues += createAndLogIssue(
                            "The Python version '$detectedVersion' detected for '$definitionFilePath' is not " +
                                "supported by python-inspector, using the highest supported version " +
                                "'$pythonVersion' instead.",
                            Severity.WARNING
                        )
                    }
                }
            }
        }

        val project = result.toOrtProject(projectType, analysisRoot, definitionFile)
        val packages = result.packages.toOrtPackages()

        return listOf(ProjectAnalyzerResult(project, packages, issues))
    }

    override fun createPackageManagerResult(projectResults: ProjectResults): PackageManagerResult =
        super.createPackageManagerResult(projectResults.deduplicate())

    internal fun runPythonInspector(
        definitionFile: File,
        environment: Map<String, String>,
        detectPythonVersion: () -> String? = { null }
    ): PythonInspector.Result {
        val pythonVersion = config.pythonVersion ?: detectPythonVersion() ?: DEFAULT_PYTHON_VERSION
        val workingDir = definitionFile.parentFile

        logger.info {
            "Resolving dependencies for '${definitionFile.absolutePath}' with Python version '$pythonVersion' and " +
                "operating system '${config.operatingSystem}'."
        }

        return runCatching {
            try {
                PythonInspector.inspect(
                    workingDir = workingDir,
                    definitionFile = definitionFile,
                    pythonVersion = pythonVersion.split('.', limit = 3).take(2).joinToString(""),
                    operatingSystem = config.operatingSystem.name,
                    analyzeSetupPyInsecurely = config.analyzeSetupPyInsecurely,
                    environment = environment
                )
            } finally {
                workingDir.resolve(".cache").safeDeleteRecursively()
            }
        }.onFailure { e ->
            e.showStackTrace()

            logger.error {
                "Unable to determine dependencies for definition file '${definitionFile.absolutePath}': " +
                    e.collectMessages()
            }
        }.getOrThrow()
    }

    private fun detectPythonVersion(workingDir: File): String? {
        // While there seems to be no formal specification, a `.python-version` file seems to be supposed to just
        // contain the plain version, see e.g. https://github.com/pyenv/pyenv/blob/21c2a3d/test/version.bats#L28.
        val pythonVersionFile = workingDir / ".python-version"
        if (!pythonVersionFile.isFile) return null
        return pythonVersionFile.readLines().firstOrNull()?.takeIf { it.firstOrNull()?.isDigit() == true }
    }
}

/**
 * Return the highest of the [supportedVersions] if [version] is newer than all of them, as python-inspector rejects
 * unknown versions. Otherwise, return [version] unchanged. As python-inspector only considers the major and minor
 * version, a patch version of the highest supported version (like "3.14.2" for "3.14") is not newer.
 */
internal fun capPythonVersion(version: String, supportedVersions: List<String>): String {
    val semver = Semver.coerce(version) ?: return version
    val highest = supportedVersions.maxByOrNull { Semver.coerce(it) ?: Semver.ZERO } ?: return version
    val highestSemver = Semver.coerce(highest) ?: return version

    return if (semver >= highestSemver.nextMinor()) highest else version
}
