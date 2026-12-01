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

package org.ossreviewtoolkit.plugins.packagemanagers.maven.tycho

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.WordSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.containExactly
import io.kotest.matchers.should

import org.xml.sax.SAXParseException

class XmlParserTest : WordSpec({
    "parseXml()" should {
        "process the elements of a document" {
            val xml = "<root><value>foo</value><value>bar</value></root>"

            val result = xml.byteInputStream().use { parseXml(it, valueCollector()) }

            result should containExactly("foo", "bar")
        }

        "not expand external entities" {
            val secretFile = tempdir().resolve("secret.txt").apply { writeText(SECRET) }
            val xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [<!ENTITY secret SYSTEM "${secretFile.toURI()}">]>
                <root><value>&secret;</value></root>
            """.trimIndent()

            xml.byteInputStream().use {
                shouldThrow<SAXParseException> {
                    parseXml(it, valueCollector())
                }
            }
        }

        "not expand internal entities" {
            val xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE root [<!ENTITY lol "lol"><!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;">]>
                <root><value>&lol2;</value></root>
            """.trimIndent()

            xml.byteInputStream().use {
                shouldThrow<SAXParseException> {
                    parseXml(it, valueCollector())
                }
            }
        }
    }
})

private const val SECRET = "SECRET-TOKEN-12345"

/** Return a handler that collects the bodies of all `value` elements. */
private fun valueCollector() =
    ElementHandler(emptyList<String>()).handleElement("value") { state, _, body -> state + body }
