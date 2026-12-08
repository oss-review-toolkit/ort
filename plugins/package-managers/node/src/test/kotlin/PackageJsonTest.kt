/*
 * Copyright (C) 2024 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

import io.kotest.core.spec.style.WordSpec
import io.kotest.matchers.collections.beEmpty
import io.kotest.matchers.collections.containExactlyInAnyOrder
import io.kotest.matchers.maps.beEmpty as beEmptyMap
import io.kotest.matchers.nulls.beNull
import io.kotest.matchers.should

import org.ossreviewtoolkit.plugins.packagemanagers.node.PackageJson.Author

class PackageJsonTest : WordSpec({
    "parsePackageJson()" should {
        "deserialize the author from a primitive node with name and email" {
            val json = """
            {
              "author": "Jane Doe <jane.doe@example.com>"
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should containExactlyInAnyOrder(
                Author(name = "Jane Doe", email = "jane.doe@example.com")
            )
        }

        "deserialize the author from a primitive node with email only" {
            val json = """
            {
              "author": "<jane.doe@example.com>"
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should containExactlyInAnyOrder(
                Author(name = "Jane Doe", email = "jane.doe@example.com")
            )
        }

        "deserialize the author from an object node" {
            val json = """
            {
              "author": {
                "name": "John Doe"
              }
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors.map { it.name } should containExactlyInAnyOrder("John Doe")
        }

        "deserialize the author from an object node with name and email" {
            val json = """
            {
              "author": {
                "name": "Some Name",
                "email": "some.other.name@example.com"
              }
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should containExactlyInAnyOrder(
                Author(name = "Some Name", email = "some.other.name@example.com")
            )
        }

        "deserialize the author from an object node with email only" {
            val json = """
            {
              "author": {
                "name": null,
                "email": "jane.doe@example.com"
              }
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should containExactlyInAnyOrder(
                Author(name = "Jane Doe", email = "jane.doe@example.com")
            )
        }

        "ignore authors from object nodes without name and email" {
            val json = """
            {
              "author": [
                {},
                {
                  "url": "https://example.com"
                },
                "John Doe"
              ]
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should containExactlyInAnyOrder(Author(name = "John Doe"))
        }

        "deserialize no author from an empty object node" {
            val json = """
            {
              "author": {}
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should beEmpty()
        }

        "deserialize the authors from an array node" {
            val json = """
            {
              "author": [
                "Jane Doe <jane.doe@example.com>",
                "John Doe"
              ]
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.authors should containExactlyInAnyOrder(
                Author(name = "Jane Doe", email = "jane.doe@example.com"),
                Author(name = "John Doe")
            )
        }

        "deserialize dependencies from an empty array node" {
            val json = """
            {
              "dependencies": [],
              "devDependencies": [],
              "optionalDependencies": []
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.dependencies should beEmptyMap()
        }

        "deserialize the repository from an empty node" {
            val json = """
            {
                "repository": {}
            }
            """.trimIndent()

            val packageJson = parsePackageJson(json)

            packageJson.repository should beNull()
        }
    }
})
