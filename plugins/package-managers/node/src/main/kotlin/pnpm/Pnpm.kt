/*
 * Copyright (C) 2019 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.plugins.packagemanagers.node.pnpm

import java.io.File

import org.apache.logging.log4j.kotlin.logger

import org.ossreviewtoolkit.analyzer.PackageManagerFactory
import org.ossreviewtoolkit.model.ProjectAnalyzerResult
import org.ossreviewtoolkit.model.config.AnalyzerConfiguration
import org.ossreviewtoolkit.model.config.Excludes
import org.ossreviewtoolkit.model.config.Includes
import org.ossreviewtoolkit.model.utils.DependencyGraphBuilder
import org.ossreviewtoolkit.plugins.api.OrtPlugin
import org.ossreviewtoolkit.plugins.api.PluginDescriptor
import org.ossreviewtoolkit.plugins.packagemanagers.node.ModuleInfoResolver
import org.ossreviewtoolkit.plugins.packagemanagers.node.NPM_RUNTIME_CONFIGURATION_FILENAME
import org.ossreviewtoolkit.plugins.packagemanagers.node.NodeCommand
import org.ossreviewtoolkit.plugins.packagemanagers.node.NodePackageManager
import org.ossreviewtoolkit.plugins.packagemanagers.node.NodePackageManagerType
import org.ossreviewtoolkit.plugins.packagemanagers.node.Scope
import org.ossreviewtoolkit.plugins.packagemanagers.node.getNames
import org.ossreviewtoolkit.plugins.packagemanagers.node.parsePackageJson
import org.ossreviewtoolkit.utils.common.CommandLineTool
import org.ossreviewtoolkit.utils.common.Os
import org.ossreviewtoolkit.utils.common.ProcessCapture
import org.ossreviewtoolkit.utils.common.nextOrNull
import org.ossreviewtoolkit.utils.common.stashFiles

import org.semver4j.range.RangeList
import org.semver4j.range.RangeListFactory

internal object PnpmCommand : CommandLineTool {
    override fun command(workingDir: File?) = if (Os.isWindows) "pnpm.cmd" else "pnpm"

    override fun getVersionRequirement(): RangeList = RangeListFactory.create(">=5.0.2")

    override fun run(vararg args: CharSequence, workingDir: File?, environment: Map<String, String>): ProcessCapture =
        super.run(
            *args,
            workingDir = workingDir,
            environment = environment.toMutableMap().apply {
                if (NodeCommand.hasUseSystemCaOption(environment)) {
                    compute("NODE_OPTIONS") { _, options ->
                        // Additional whitespaces do not matter when separating options.
                        "${options.orEmpty()} --use-system-ca"
                    }
                }
            }
        )
}

/** The [PNPM package manager](https://pnpm.io/). */
@OrtPlugin(
    id = "PNPM",
    displayName = "PNPM",
    summary = "The PNPM package manager for Node.js.",
    factory = PackageManagerFactory::class
)
class Pnpm(override val descriptor: PluginDescriptor = PnpmFactory.descriptor) :
    NodePackageManager(NodePackageManagerType.PNPM) {
    override val globsForDefinitionFiles = listOf(NodePackageManagerType.DEFINITION_FILE)

    private lateinit var environment: Map<String, String>

    private val moduleInfoResolver = ModuleInfoResolver.create { workingDir, moduleId ->
        runCatching {
            // Note that pnpm does not actually implement the "info" subcommand itself, but just forwards to npm, see
            // https://github.com/pnpm/pnpm/issues/5935.
            val process = PnpmCommand.run(
                "info", "--json", moduleId,
                workingDir = workingDir,
                environment = environment
            ).requireSuccess()
            parsePackageJson(process.stdout)
        }.onFailure { e ->
            logger.warn { "Error getting module info for $moduleId: ${e.message.orEmpty()}" }
        }.getOrNull()
    }

    private val handler = PnpmDependencyHandler(moduleInfoResolver)

    override val graphBuilder = DependencyGraphBuilder(handler)

    override fun beforeResolution(
        analysisRoot: File,
        definitionFiles: List<File>,
        analyzerConfig: AnalyzerConfiguration,
        environment: Map<String, String>
    ) {
        super.beforeResolution(analysisRoot, definitionFiles, analyzerConfig, environment)

        PnpmCommand.checkVersion(environment = environment)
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
        this.environment = environment

        // Handle file creation or changes caused by executing 'pnpm config set'.
        return stashFiles(
            definitionFile.resolveSibling(NPM_RUNTIME_CONFIGURATION_FILENAME),
            definitionFile.resolveSibling("pnpm-workspace.yaml"),
            copy = true
        ).use {
            resolveDependenciesInternal(
                analysisRoot,
                definitionFile,
                excludes,
                includes
            )
        }
    }

    private fun resolveDependenciesInternal(
        analysisRoot: File,
        definitionFile: File,
        excludes: Excludes,
        includes: Includes
    ): List<ProjectAnalyzerResult> {
        val workingDir = definitionFile.parentFile
        moduleInfoResolver.workingDir = workingDir
        val scopes = Scope.entries.filterNot { scope -> scope.isExcluded(excludes, includes) }

        useIsolatedNodeLinker(workingDir)
        installDependencies(workingDir, scopes)

        val workspaceModuleDirs = getWorkspaceModuleDirs(workingDir)
        handler.setWorkspaceModuleDirs(workspaceModuleDirs)

        val moduleInfosForScope = scopes.associateWith { scope -> listModules(workingDir, scope) }
        requestAllPackageDetails(moduleInfosForScope) // Warm-up the cache.

        return workspaceModuleDirs.map { projectDir ->
            val packageJsonFile = projectDir.resolve(NodePackageManagerType.DEFINITION_FILE)
            val project = parseProject(packageJsonFile, analysisRoot)

            scopes.forEach { scope ->
                val moduleInfo = moduleInfosForScope.getValue(scope).single { it.path == projectDir.absolutePath }
                graphBuilder.addDependencies(
                    projectId = project.id,
                    scopeName = scope.descriptor,
                    dependencies = moduleInfo.getRelevantScopeDependencies(scope)
                )
            }

            ProjectAnalyzerResult(
                project = project.copy(scopeNames = scopes.getNames()),
                packages = emptySet()
            )
        }
    }

    private fun requestAllPackageDetails(moduleInfosForScope: Map<Scope, List<ModuleInfo>>) {
        val dependencies = moduleInfosForScope.flatMap { (scope, moduleInfos) ->
            moduleInfos.flatMap { it.getRelevantScopeDependencies(scope) }
        }

        moduleInfoResolver.getModuleInfos(handler.getAllPackageModuleIds(dependencies))
    }

    private fun ModuleInfo.getRelevantScopeDependencies(scope: Scope) =
        getScopeDependencies(scope).filter { handler.isRelevant(it) }

    private fun useIsolatedNodeLinker(workingDir: File) {
        // Always use the 'isolated' (default) node linker, to not have to deal with multiple ways of
        // module file organization.
        PnpmCommand.run(
            "config", "set", "node-linker", "isolated", "--location", "project",
            workingDir = workingDir,
            environment = environment
        ).requireSuccess()
    }

    private fun getWorkspaceModuleDirs(workingDir: File): Set<File> {
        val json = PnpmCommand.run(
            "list", "--json", "--only-projects", "--recursive",
            workingDir = workingDir,
            environment = environment
        ).requireSuccess().stdout

        val listResult = parsePnpmList(json)
        return listResult.findModulesFor(workingDir).mapTo(mutableSetOf()) { File(it.path) }
    }

    private fun listModules(workingDir: File, scope: Scope): List<ModuleInfo> {
        val scopeOption = when (scope) {
            Scope.DEPENDENCIES -> "--prod"
            Scope.DEV_DEPENDENCIES -> "--dev"
        }

        val json = PnpmCommand.run(
            "list", "--json", "--recursive", "--depth", "Infinity", scopeOption,
            workingDir = workingDir,
            environment = environment
        ).requireSuccess().stdout

        return parsePnpmList(json).flatten().toList()
    }

    private fun installDependencies(workingDir: File, scopes: Collection<Scope>) {
        val args = listOfNotNull(
            "install",
            "--config.ignorePnpmfile=true", // Ignore the "pnpmfile.mjs" to ensure no script gets executed.
            "--config.trustLockfile=true", // Trust the lockfile and skip verification.
            "--config.updateNotifier=false", // Disable checking for PNPM updates.
            "--frozen-lockfile", // Fail to install if the lockfile does not exist or is outdated.
            "--ignore-scripts", // Do not execute any scripts defined in the project or its dependencies.
            "--prod".takeUnless { Scope.DEV_DEPENDENCIES in scopes }
        )

        PnpmCommand.run(*args.toTypedArray(), workingDir = workingDir, environment = environment).requireSuccess()
    }
}

private fun ModuleInfo.getScopeDependencies(scope: Scope) =
    when (scope) {
        Scope.DEPENDENCIES -> buildList {
            addAll(dependencies.values)
            addAll(optionalDependencies.values)
        }

        Scope.DEV_DEPENDENCIES -> devDependencies.values.toList()
    }

/**
 * Find the [List] of [ModuleInfo] objects for the project in the given [workingDir]. If there are nested projects,
 * the `pnpm list` command yields multiple arrays with modules. In this case, only the top-level project should be
 * analyzed. This function tries to detect the corresponding [ModuleInfo]s based on the [workingDir]. If this is not
 * possible, as a fallback the first list of [ModuleInfo] objects is returned.
 */
private fun Sequence<List<ModuleInfo>>.findModulesFor(workingDir: File): List<ModuleInfo> {
    val moduleInfosIterator = iterator()
    val first = moduleInfosIterator.nextOrNull() ?: return emptyList()

    return moduleInfosIterator.asSequence().find { infos ->
        infos.any { File(it.path).absoluteFile == workingDir }
    } ?: first
}
