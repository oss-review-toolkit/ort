/*
 * Copyright (C) 2020 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

import com.intellij.core.CoreApplicationEnvironment
import com.intellij.openapi.application.ApplicationManager
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.PsiWhiteSpaceImpl
import com.intellij.psi.impl.source.tree.TreeCopyHandler

import dev.detekt.api.AutoCorrectable
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.modifiedText

import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtImportList
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.psiUtil.allChildren
import org.jetbrains.kotlin.resolve.ImportPath

class OrtImportOrder(
    config: Config
) : Rule(config, "Reports files that do not follow ORT's order for imports"), AutoCorrectable {
    private val commonTopLevelDomains = listOf("com", "org", "io")

    private lateinit var workingFile: KtFile

    override fun visit(root: KtFile) {
        // Create a writable copy of the file if auto-correct is enabled. For the general idea see:
        // https://github.com/detekt/detekt/blob/v2.0.0-alpha.1/detekt-rules-ktlint-wrapper/src/main/kotlin/dev/detekt/rules/ktlintwrapper/KtlintRule.kt#L44-L58
        workingFile = if (autoCorrect) {
            // This extension is required to be able to modify the list of imports programmatically. Register it
            // lazily as the application is not initialized yet when the rule is constructed, e.g. in tests.
            val extensionArea = ApplicationManager.getApplication().extensionArea
            if (!extensionArea.hasExtensionPoint(TreeCopyHandler.EP_NAME)) {
                @Suppress("UnstableApiUsage")
                CoreApplicationEnvironment.registerExtensionPoint(
                    extensionArea,
                    TreeCopyHandler.EP_NAME,
                    TreeCopyHandler::class.java
                )
            }

            KtPsiFactory(root.project).createPhysicalFile(
                fileName = root.name,
                text = root.modifiedText ?: root.text
            )
        } else {
            root
        }

        super.visit(workingFile)

        if (autoCorrect && workingFile.modificationStamp > 0) {
            root.modifiedText = workingFile.text
        }
    }

    override fun visitImportList(importList: KtImportList) {
        super.visitImportList(importList)

        // Need to call importList.node.getChildren(null) instead of importList.getChildren(),
        // since the latter returns the imports without blank lines.
        val children = importList.node.getChildren(null)

        if (children.isEmpty()) return

        val importPaths = children.mapNotNull {
            when (val psi = it.psi) {
                is KtImportDirective -> psi.importPath.toString()

                // Between two imports there is a child PSI of type whitespace.
                // For 'n' blank lines in between, the text of this child contains
                // 'n + 1' line breaks. Thus, a single blank line is represented by "\n\n".
                is PsiWhiteSpace -> if (psi.text == "\n\n") "" else null

                else -> null
            }
        }

        val expectedImportOrder = createExpectedImportOrder(importPaths)

        if (importPaths != expectedImportOrder) {
            // Create the finding before auto-correcting as the location cannot be determined for modified elements.
            val finding = Finding(
                Entity.from(importList),
                "Imports are not sorted alphabetically or single blank lines are missing between different top-level " +
                    "packages"
            )

            if (autoCorrect) fixImportListOrder(checkNotNull(workingFile.importList), expectedImportOrder)

            report(finding)
        }
    }

    private fun fixImportListOrder(importList: KtImportList, expectedImportOrder: List<String>) {
        val project = importList.project
        val factory = KtPsiFactory(project)

        // Remove all existing imports and re-add them in the expected order. Only separate the entries by line breaks,
        // as the whitespace following the import list is not part of it and remains untouched.
        importList.allChildren.toList().forEach { it.delete() }
        expectedImportOrder.forEachIndexed { index, importPath ->
            if (importPath.isNotEmpty()) {
                val import = importPath.substringBefore(" as ").trim()
                val alias = importPath.substringAfter(" as ", "")
                    .takeIf { it.isNotBlank() }?.let { Name.identifier(it.trim()) }
                val importDirective = factory.createImportDirective(ImportPath(FqName(import), false, alias))
                importList.add(importDirective)
            }

            if (index < expectedImportOrder.lastIndex) importList.addNewLine()
        }
    }

    private fun createExpectedImportOrder(importPaths: List<String>): List<String> {
        val expectedImportPaths = mutableListOf<String>()

        val (importPathsWithDot, importPathsWithoutDot) = importPaths.filter(String::isNotEmpty)
            .sorted()
            .partition { '.' in it }

        val sortedImportPathsWithDotAndBlankLines = createImportListWithBlankLines(importPathsWithDot)

        expectedImportPaths += importPathsWithoutDot
        if (expectedImportPaths.isNotEmpty()) expectedImportPaths += ""

        expectedImportPaths += sortedImportPathsWithDotAndBlankLines
        if (expectedImportPaths.isNotEmpty()) expectedImportPaths.removeLast()

        return expectedImportPaths
    }

    private fun createImportListWithBlankLines(importPaths: List<String>): List<String> {
        val pathsWithBlankLines = mutableListOf<String>()

        importPaths.groupBy { getTopLevelPackage(it) }.forEach {
            pathsWithBlankLines += it.value
            pathsWithBlankLines += ""
        }

        return pathsWithBlankLines
    }

    private fun getTopLevelPackage(importPath: String): String {
        val dotIndex = importPath.indexOf(".")
        var topLevelName = importPath.substring(0, dotIndex)

        if (topLevelName in commonTopLevelDomains) {
            val secondDotIndex = importPath.indexOf(".", dotIndex + 1)
            topLevelName = importPath.substring(0, secondDotIndex)
        }

        return topLevelName
    }
}

private fun KtImportList.addNewLine() = node.addChild(PsiWhiteSpaceImpl("\n"), null)
