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

package org.ossreviewtoolkit.utils.ort.storage

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

import org.ossreviewtoolkit.utils.common.div
import org.ossreviewtoolkit.utils.common.safeMkdirs

/**
 * A [FileStorage] that stores files in a [directory] of the local file system. The [read] and [write] operations are
 * [Synchronized].
 */
open class LocalFileStorage(
    /** The directory used to store files in. */
    val directory: File
) : FileStorage {
    val mutex = Mutex()

    /**
     * Return the internally used path, which might differ from the provided [path] e.g. in case a suffix is added to
     * denote a compression scheme.
     */
    open fun transformPath(path: String): String = path

    /** Wrap the [inputStream] of a stored file, e.g. to decompress it. */
    protected open fun wrapInputStream(inputStream: InputStream): InputStream = inputStream

    /** Wrap the [outputStream] of a stored file, e.g. to compress it. */
    protected open fun wrapOutputStream(outputStream: OutputStream): OutputStream = outputStream

    override suspend fun exists(path: String) =
        withContext(Dispatchers.IO) {
            // Unlike File.exists(), this throws on I/O errors like missing permissions instead of returning false.
            try {
                val file = directory / transformPath(path)
                Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                true
            } catch (_: NoSuchFileException) {
                false
            }
        }

    override suspend fun read(path: String): InputStream =
        withContext(Dispatchers.IO) {
            val file = resolveSafely(path)
            val inputStream = mutex.withLock { file.inputStream() }

            try {
                wrapInputStream(inputStream)
            } catch (e: IOException) {
                inputStream.close()
                throw e
            }
        }

    override suspend fun write(path: String, inputStream: InputStream) {
        inputStream.use {
            withContext(Dispatchers.IO) {
                val file = resolveSafely(path)
                file.parentFile.safeMkdirs()

                mutex.withLock {
                    file.outputStream().use { fileOutput ->
                        wrapOutputStream(fileOutput).use { wrappedOutput ->
                            it.copyTo(wrappedOutput)
                        }
                    }
                }
            }
        }
    }

    override suspend fun delete(path: String): Boolean =
        withContext(Dispatchers.IO) {
            val file = directory / transformPath(path)
            mutex.withLock { file.delete() }
        }

    /**
     * Resolve [path] against [directory] and throw an [IllegalArgumentException] if the resolved file is not in
     * [directory].
     */
    private fun resolveSafely(path: String): File =
        (directory / transformPath(path)).also {
            require(it.canonicalFile.startsWith(directory.canonicalFile)) {
                "Path '$path' is not in directory '${directory.invariantSeparatorsPath}'."
            }
        }
}
