/*
 * Copyright (C) 2021 The ORT Project Copyright Holders <https://github.com/oss-review-toolkit/ort/blob/main/NOTICE>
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

package org.ossreviewtoolkit.scanner.storages

import java.sql.SQLException

import javax.sql.DataSource

import org.apache.logging.log4j.kotlin.logger

import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.SchemaUtils.withDataBaseLock
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnoreAndGetId
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll

import org.ossreviewtoolkit.model.ArtifactProvenance
import org.ossreviewtoolkit.model.KnownProvenance
import org.ossreviewtoolkit.model.RepositoryProvenance
import org.ossreviewtoolkit.model.ScanResult
import org.ossreviewtoolkit.model.ScanSummary
import org.ossreviewtoolkit.model.ScannerDetails
import org.ossreviewtoolkit.model.utils.DatabaseUtils.checkDatabaseEncoding
import org.ossreviewtoolkit.model.utils.DatabaseUtils.suspendTransaction
import org.ossreviewtoolkit.model.utils.DatabaseUtils.tableExists
import org.ossreviewtoolkit.model.utils.DatabaseUtils.transaction
import org.ossreviewtoolkit.scanner.ProvenanceBasedScanStorage
import org.ossreviewtoolkit.scanner.ScanStorageException
import org.ossreviewtoolkit.scanner.ScannerMatcher
import org.ossreviewtoolkit.scanner.storages.utils.jsonb
import org.ossreviewtoolkit.scanner.utils.requireEmptyVcsPath
import org.ossreviewtoolkit.utils.common.collectMessages
import org.ossreviewtoolkit.utils.ort.showStackTrace

class ProvenanceBasedPostgresStorage(
    /** The JDBC data source to obtain database connections. */
    private val dataSource: Lazy<DataSource>,

    /** The name of the table used for storing scan results. */
    private val tableName: String = "provenance_scan_results"
) : ProvenanceBasedScanStorage {
    private val table = ProvenanceScanResults(tableName)

    /** The [Database] instance on which all operations are executed. */
    private val database by lazy {
        Database.connect(dataSource.value).apply {
            transaction {
                withDataBaseLock {
                    if (!tableExists(tableName)) {
                        checkDatabaseEncoding()
                        @Suppress("DEPRECATION")
                        SchemaUtils.createMissingTablesAndColumns(table)
                    }
                }
            }
        }
    }

    override suspend fun read(provenance: KnownProvenance, scannerMatcher: ScannerMatcher?): List<ScanResult> {
        requireEmptyVcsPath(provenance)

        try {
            return database.suspendTransaction {
                val query = table.selectAll().where { table.matches(provenance) }

                // Use the provided provenance for the result instead of building it from the stored values, because in
                // the case of a RepositoryRevision only the resolved revision matters, therefore the VcsInfo.revision
                // is not stored in the database.
                query.mapNotNull {
                    val details = ScannerDetails(
                        name = it[table.scannerName],
                        version = it[table.scannerVersion],
                        configuration = it[table.scannerConfiguration]
                    )

                    if (scannerMatcher?.matches(details) != false) {
                        ScanResult(provenance, details, it[table.scanSummary])
                    } else {
                        null
                    }
                }
            }
        } catch (e: SQLException) {
            e.showStackTrace()

            throw ScanStorageException(e)
        }
    }

    // TODO: Override read(provenance, scannerMatcher) to make it more efficient by matching the scanner details in the
    //       query.

    override suspend fun write(scanResult: ScanResult): Boolean {
        val provenance = scanResult.provenance

        requireEmptyVcsPath(provenance)

        if (provenance !is KnownProvenance) {
            throw ScanStorageException("Scan result must have a known provenance, but it is $provenance.")
        }

        var rowId: EntityID<Int>? = null

        try {
            database.suspendTransaction {
                rowId = table.insertIgnoreAndGetId {
                    when (provenance) {
                        is ArtifactProvenance -> {
                            it[artifactUrl] = provenance.sourceArtifact.url
                            it[artifactHash] = provenance.sourceArtifact.hash.value
                        }

                        is RepositoryProvenance -> {
                            it[vcsType] = provenance.vcsInfo.type.toString()
                            it[vcsUrl] = provenance.vcsInfo.url
                            it[vcsRevision] = provenance.resolvedRevision
                        }
                    }

                    it[scannerName] = scanResult.scanner.name
                    it[scannerVersion] = scanResult.scanner.version
                    it[scannerConfiguration] = scanResult.scanner.configuration
                    it[scanSummary] = scanResult.summary
                }
            }
        } catch (e: SQLException) {
            e.showStackTrace()

            logger.error { "Could not write scan result: ${e.collectMessages()}" }

            throw ScanStorageException(e)
        }

        if (rowId == null) {
            logger.debug {
                "Not writing scan result because storage already contains a result for ${scanResult.provenance} and " +
                    "${scanResult.scanner}."
            }
        }

        return rowId != null
    }

    override suspend fun delete(provenance: KnownProvenance, scannerMatcher: ScannerMatcher?): Boolean {
        requireEmptyVcsPath(provenance)

        val deletedRows = try {
            database.suspendTransaction {
                if (scannerMatcher == null) {
                    table.deleteWhere { table.matches(provenance) }
                } else {
                    // The scanner matcher cannot be expressed in SQL, so filter the rows to delete by their IDs.
                    val ids = table
                        .select(table.id, table.scannerName, table.scannerVersion, table.scannerConfiguration)
                        .where { table.matches(provenance) }
                        .filter {
                            val details = ScannerDetails(
                                name = it[table.scannerName],
                                version = it[table.scannerVersion],
                                configuration = it[table.scannerConfiguration]
                            )

                            scannerMatcher.matches(details)
                        }.map { it[table.id] }

                    if (ids.isEmpty()) 0 else table.deleteWhere { table.id inList ids }
                }
            }
        } catch (e: SQLException) {
            e.showStackTrace()

            logger.error { "Could not delete scan results: ${e.collectMessages()}" }

            throw ScanStorageException(e)
        }

        return deletedRows > 0
    }
}

private class ProvenanceScanResults(tableName: String) : IntIdTable(tableName) {
    val artifactUrl = text("artifact_url").nullable()
    val artifactHash = text("artifact_hash").nullable()
    val vcsType = text("vcs_type").nullable()
    val vcsUrl = text("vcs_url").nullable()
    val vcsRevision = text("vcs_revision").nullable()
    val scannerName = text("scanner_name")
    val scannerVersion = text("scanner_version")
    val scannerConfiguration = text("scanner_configuration")
    val scanSummary = jsonb<ScanSummary>("scan_summary")

    init {
        // Indices to prevent duplicate entries.
        uniqueIndex(artifactUrl, artifactHash, scannerName, scannerVersion, scannerConfiguration)
        uniqueIndex(vcsType, vcsUrl, vcsRevision, scannerName, scannerVersion, scannerConfiguration)

        // Indices to improve lookup performance.
        index(isUnique = false, artifactUrl, artifactHash)
        index(isUnique = false, vcsType, vcsUrl, vcsRevision)
    }

    /** Return the condition to select the rows stored for the given [provenance]. */
    fun matches(provenance: KnownProvenance): Op<Boolean> =
        when (provenance) {
            is ArtifactProvenance -> {
                artifactUrl eq provenance.sourceArtifact.url and (artifactHash eq provenance.sourceArtifact.hash.value)
            }

            is RepositoryProvenance -> {
                vcsType eq provenance.vcsInfo.type.toString() and
                    (vcsUrl eq provenance.vcsInfo.url) and
                    (vcsRevision eq provenance.resolvedRevision)
            }
        }
}
