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

package org.ossreviewtoolkit.utils.ort

import io.kotest.assertions.throwables.shouldNotThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.WordSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.maps.beEmpty as beEmptyMap
import io.kotest.matchers.maps.containExactly as containExactlyEntries
import io.kotest.matchers.nulls.beNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe

import org.ossreviewtoolkit.utils.spdx.SpdxConstants
import org.ossreviewtoolkit.utils.spdx.SpdxLicense
import org.ossreviewtoolkit.utils.spdxexpression.SpdxDeclaredLicenseMapper
import org.ossreviewtoolkit.utils.spdxexpression.SpdxException
import org.ossreviewtoolkit.utils.spdxexpression.SpdxExpression
import org.ossreviewtoolkit.utils.spdxexpression.SpdxLicenseIdExpression
import org.ossreviewtoolkit.utils.spdxexpression.SpdxOperator
import org.ossreviewtoolkit.utils.spdxexpression.SpdxSimpleLicenseMapper
import org.ossreviewtoolkit.utils.spdxexpression.toExpression
import org.ossreviewtoolkit.utils.spdxexpression.toSpdx

class DeclaredLicenseProcessorTest : WordSpec({
    /** A map of declared license strings found in open source packages to SPDX expressions. */
    val builtInLicenseMapping = buildMap<String, SpdxExpression> {
        putAll(SpdxDeclaredLicenseMapper.AMBIGUOUS_MAPPING)
        putAll(SpdxDeclaredLicenseMapper.MAPPING)
        putAll(SpdxSimpleLicenseMapper.AMBIGUOUS_SIMPLE_MAPPING)
        putAll(SpdxSimpleLicenseMapper.DEPRECATED_MAPPING)
        putAll(SpdxSimpleLicenseMapper.SIMPLE_MAPPING)
    }

    "process(String)" should {
        "return non-deprecated license expressions for all built-in license mapping keys" {
            builtInLicenseMapping.keys.forAll { declaredLicense ->
                val processedLicense = DeclaredLicenseProcessor.process(declaredLicense)

                processedLicense shouldNotBeNull {
                    shouldNotThrow<SpdxException> {
                        validate(SpdxExpression.Strictness.ALLOW_CURRENT)
                    }
                }
            }
        }

        "remove prefixes and suffixes" {
            val processedLicense = DeclaredLicenseProcessor.process(
                "https://choosealicense.com/licenses/apache-2.0.txt"
            )

            processedLicense shouldBe SpdxLicenseIdExpression("Apache-2.0")
        }
    }

    "process(Set<String>)" should {
        "combine the declared licenses with the AND operator" {
            val declaredLicenses = setOf("Apache-2.0 OR MIT", "GPL-2.0-or-later")

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses, operator = SpdxOperator.AND)

            processedLicenses.spdxExpression shouldBe "(Apache-2.0 OR MIT) AND GPL-2.0-or-later".toSpdx()
        }

        "combine the declared licenses with the OR operator" {
            val declaredLicenses = setOf("Apache-2.0 AND MIT", "GPL-2.0-or-later")

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses, operator = SpdxOperator.OR)

            processedLicenses.spdxExpression shouldBe "(Apache-2.0 AND MIT) OR GPL-2.0-or-later".toSpdx()
        }

        "de-duplicate identical licenses" {
            val declaredLicenses = setOf("Apache2", "Apache-2")

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses)

            processedLicenses.spdxExpression shouldBe SpdxLicenseIdExpression("Apache-2.0")
            processedLicenses.mapped should containExactlyEntries(
                "Apache2" to SpdxLicense.APACHE_2_0.toExpression() as SpdxExpression,
                "Apache-2" to SpdxLicense.APACHE_2_0.toExpression() as SpdxExpression
            )
            processedLicenses.unmapped should beEmpty()
        }

        "return an SPDX expression with the valid, but not the invalid license" {
            val declaredLicenses = setOf("Apache-2.0", "invalid")

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses)

            processedLicenses.spdxExpression shouldBe SpdxLicenseIdExpression("Apache-2.0")
            processedLicenses.mapped should beEmptyMap()
            processedLicenses.unmapped should containExactly("invalid")
        }

        "return the same expression for a compound AND expression" {
            val declaredLicenses = setOf("Apache-2.0 AND LicenseRef-Proprietary")

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses)

            processedLicenses.spdxExpression shouldBe SpdxExpression.parse("Apache-2.0 AND LicenseRef-Proprietary")
            processedLicenses.mapped should beEmptyMap()
            processedLicenses.unmapped should beEmpty()
        }

        "apply the custom license mapping" {
            val declaredLicenses = setOf("Apache-2.0", "https://domain/path/license.html")
            val customLicenseMapping = mapOf("https://domain/path/license.html" to "MIT".toSpdx())

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses, customLicenseMapping)

            processedLicenses.spdxExpression shouldBe "Apache-2.0 AND MIT".toSpdx()
            processedLicenses.mapped should containExactlyEntries("https://domain/path/license.html" to "MIT".toSpdx())
            processedLicenses.unmapped should beEmpty()
        }

        "discard licenses which are mapped to 'NONE' by the custom license mapping" {
            val declaredLicenses = setOf("Copyright (c) the authors.", "Apache-2.0", "MIT")
            val customLicenseMapping = mapOf("Copyright (c) the authors." to SpdxConstants.NONE.toSpdx())

            val processedLicenses = DeclaredLicenseProcessor.process(declaredLicenses, customLicenseMapping)

            processedLicenses.spdxExpression shouldBe "Apache-2.0 AND MIT".toSpdx()
            processedLicenses.mapped should containExactlyEntries(
                "Copyright (c) the authors." to SpdxConstants.NONE.toSpdx()
            )
            processedLicenses.unmapped should beEmpty()
        }
    }

    "The built-in license mapping" should {
        "not contain any entry which is made redundant by stripUrlSurroundings()" {
            builtInLicenseMapping.forAll { (license, expression) ->
                val strippedLicense = DeclaredLicenseProcessor.stripUrlSurroundings(license)
                    .takeUnless { it == license } ?: return@forAll

                withClue("Stripping '$license' to '$strippedLicense' makes the mapping to '$expression' redundant") {
                    SpdxSimpleLicenseMapper.getInstance().map(strippedLicense) should beNull()
                }
            }
        }
    }
})
