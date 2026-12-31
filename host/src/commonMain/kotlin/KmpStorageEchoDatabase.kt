package dev.brahmkshatriya.echo.host

import dev.brahmkshatriya.echo.dsl.EchoDatabase
import dev.brahmkshatriya.echo.dsl.EchoStorage
import dev.brahmkshatriya.echo.manifest.validateSafeExtensionIdentifier
import dev.brahmkshatriya.echo.models.DbColumn
import dev.brahmkshatriya.echo.models.DbColumnType
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbMutation
import dev.brahmkshatriya.echo.models.DbPageResult
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.DbTableSchema
import dev.brahmkshatriya.echo.models.DbValue
import dev.brahmkshatriya.kmpstorage.KmpStorage
import dev.brahmkshatriya.kmpstorage.db.KmpDatabase
import dev.brahmkshatriya.kmpstorage.db.KmpDbConfigBuilder
import dev.brahmkshatriya.kmpstorage.db.KmpDbDowngradePolicy
import dev.brahmkshatriya.kmpstorage.db.KmpDbFilterBuilder
import dev.brahmkshatriya.kmpstorage.db.KmpDbQueryBuilder
import dev.brahmkshatriya.kmpstorage.db.KmpDbRow
import dev.brahmkshatriya.kmpstorage.db.KmpDbSortOrder
import dev.brahmkshatriya.kmpstorage.db.KmpDbValuesBuilder
import dev.brahmkshatriya.kmpstorage.db.KmpDbWriteSession
import dev.brahmkshatriya.kmpstorage.db.openDatabase

private val SAFE_SQL_IDENTIFIER = Regex("^[a-zA-Z_][a-zA-Z0-9_]{0,63}$")

/**
 * Persistent [EchoDatabase] implementation backed by `kmpstorage-db` (native OS SQLite on
 * JVM/Android/Linux/Windows/Apple, IndexedDB on Web, or in-memory on `InMemoryKmpStorage`).
 *
 * All database, table, column, and index names are strictly validated before touching the backing
 * store, and database filenames are isolated under an extension- or package-scoped namespace so
 * extensions can never collide with each other or with Echo's own database.
 */
public class KmpStorageEchoDatabase private constructor(
    private val db: KmpDatabase,
    private val tablesByName: Map<String, DbTableSchema>,
    private val columnsByTable: Map<String, Map<String, DbColumn>>,
) : EchoDatabase {
    override suspend fun get(table: String, key: DbValue): Map<String, DbValue>? {
        val tableSchema = requireTable(table)
        requireSinglePrimaryKey(tableSchema)
        val rawKey = key.toNonNullKey()
        return db.get(table, rawKey)?.toDbRow(tableSchema)
    }

    override suspend fun getByKeys(table: String, keys: List<DbValue>): List<Map<String, DbValue>> {
        val tableSchema = requireTable(table)
        requireSinglePrimaryKey(tableSchema)
        if (keys.isEmpty()) return emptyList()
        val rawKeys = keys.map { it.toNonNullKey() }
        return db.read {
            rawKeys.mapNotNull { key -> get(table, key)?.toDbRow(tableSchema) }
        }
    }

    override suspend fun query(query: DbQuery): List<Map<String, DbValue>> {
        val tableSchema = requireTable(query.table)
        val projected = resolveProjectedColumns(tableSchema, query.columns)
        return db.query(query.table) {
            applyDbQuery(query, tableSchema)
        }.map { row -> row.toDbRow(projected) }
    }

    override suspend fun queryPage(query: DbQuery): DbPageResult {
        val tableSchema = requireTable(query.table)
        val projected = resolveProjectedColumns(tableSchema, query.columns)
        val filterBlock = buildFilterBlock(query.filter, tableSchema)
        return db.read {
            val total = count(query.table, filterBlock)
            val rows = query(query.table) {
                applyDbQuery(query, tableSchema)
            }.map { row -> row.toDbRow(projected) }
            DbPageResult(rows = rows, totalCount = total)
        }
    }

    override suspend fun count(table: String, filter: DbFilter?): Long {
        val tableSchema = requireTable(table)
        val filterBlock = buildFilterBlock(filter, tableSchema)
        return db.count(table, filterBlock)
    }

    override suspend fun write(mutations: List<DbMutation>) {
        if (mutations.isEmpty()) return
        db.write {
            for (mutation in mutations) {
                applyMutation(mutation)
            }
        }
    }

    override suspend fun close() {
        db.close()
    }

    private suspend fun KmpDbWriteSession.applyMutation(mutation: DbMutation) {
        when (mutation) {
            is DbMutation.Put -> {
                requireTable(mutation.table)
                put(mutation.table) { populateRowValues(mutation.row) }
            }

            is DbMutation.PutAll -> {
                requireTable(mutation.table)
                for (row in mutation.rows) {
                    put(mutation.table) { populateRowValues(row) }
                }
            }

            is DbMutation.UpdateByKey -> {
                val tableSchema = requireTable(mutation.table)
                requireSinglePrimaryKey(tableSchema)
                val rawKey = mutation.key.toNonNullKey()
                updateByKey(mutation.table, rawKey) { populateRowValues(mutation.values) }
            }

            is DbMutation.DeleteByKey -> {
                val tableSchema = requireTable(mutation.table)
                requireSinglePrimaryKey(tableSchema)
                deleteByKey(mutation.table, mutation.key.toNonNullKey())
            }

            is DbMutation.DeleteByKeys -> {
                val tableSchema = requireTable(mutation.table)
                requireSinglePrimaryKey(tableSchema)
                for (key in mutation.keys) {
                    deleteByKey(mutation.table, key.toNonNullKey())
                }
            }

            is DbMutation.DeleteWhere -> {
                val tableSchema = requireTable(mutation.table)
                deleteWhere(mutation.table) { applyDbFilter(mutation.filter, tableSchema) }
            }

            is DbMutation.Clear -> {
                requireTable(mutation.table)
                clear(mutation.table)
            }
        }
    }

    private fun requireTable(table: String): DbTableSchema =
        tablesByName[table] ?: throw IllegalArgumentException("Unknown database table '$table'")

    private fun requireSinglePrimaryKey(tableSchema: DbTableSchema) {
        require(tableSchema.primaryKey.size == 1) {
            "Table '${tableSchema.name}' must have a single-column primary key for key operations"
        }
    }

    private fun resolveProjectedColumns(
        tableSchema: DbTableSchema,
        columns: List<String>?,
    ): List<DbColumn> {
        if (columns == null) return tableSchema.columns
        val colMap = columnsByTable.getValue(tableSchema.name)
        return columns.map { colName ->
            colMap[colName] ?: throw IllegalArgumentException(
                "Unknown column '$colName' in table '${tableSchema.name}'",
            )
        }
    }

    private fun buildFilterBlock(
        filter: DbFilter?,
        tableSchema: DbTableSchema,
    ): (KmpDbFilterBuilder.() -> Unit)? = filter?.let { f ->
        { applyDbFilter(f, tableSchema) }
    }

    private fun KmpDbQueryBuilder.applyDbQuery(query: DbQuery, tableSchema: DbTableSchema) {
        query.filter?.let { filter ->
            where { applyDbFilter(filter, tableSchema) }
        }
        for ([column, ascending] in query.orderBy) {
            val direction = if (ascending) KmpDbSortOrder.Asc else KmpDbSortOrder.Desc
            orderBy(column, direction)
        }
        query.limit?.let { limit(it.coerceAtLeast(0)) }
        query.offset?.takeIf { it > 0 }?.let { offset(it) }
    }

    private fun KmpDbRow.toDbRow(tableSchema: DbTableSchema): Map<String, DbValue> =
        toDbRow(tableSchema.columns)

    private fun KmpDbRow.toDbRow(columns: List<DbColumn>): Map<String, DbValue> {
        val result = LinkedHashMap<String, DbValue>(columns.size)
        for (col in columns) {
            result[col.name] = readCell(this, col)
        }
        return result
    }

    public companion object {
        public suspend fun open(
            storage: KmpStorage,
            namespace: String,
            name: String,
            schema: DbSchema,
            area: EchoStorage.StorageArea = EchoStorage.StorageArea.Persistent,
        ): KmpStorageEchoDatabase {
            val safeNamespace = validateSafeExtensionIdentifier(namespace, "databaseNamespace")
            val safeName = validateSafeExtensionIdentifier(name, "databaseName")
            validateSchema(schema)
            val scopedDbName = "${safeNamespace}_$safeName"
            val opened = storage.openDatabase(
                name = scopedDbName,
                area = area.toKmpStorageArea(),
            ) {
                configureKmpDbSchema(schema)
            }
            val tablesByName = schema.tables.associateBy { it.name }
            val columnsByTable = schema.tables.associate { table ->
                table.name to table.columns.associateBy { it.name }
            }
            return KmpStorageEchoDatabase(
                db = opened,
                tablesByName = tablesByName,
                columnsByTable = columnsByTable,
            )
        }
    }
}

private fun validateSqlIdentifier(name: String, kind: String) {
    require(SAFE_SQL_IDENTIFIER.matches(name)) {
        "Invalid SQL $kind identifier '$name': must match ${SAFE_SQL_IDENTIFIER.pattern}"
    }
}

private fun validateSchema(schema: DbSchema) {
    require(schema.version >= 1) { "Database schema version must be >= 1, got ${schema.version}" }
    for ([tableName, columns, primaryKey, indexes] in schema.tables) {
        validateSqlIdentifier(tableName, "table")
        for ([colName] in columns) {
            validateSqlIdentifier(colName, "column")
        }
        for (pk in primaryKey) {
            validateSqlIdentifier(pk, "primaryKey column")
        }
        for ([idxName, idxColumns] in indexes) {
            validateSqlIdentifier(idxName, "index")
            for (idxCol in idxColumns) {
                validateSqlIdentifier(idxCol, "index column")
            }
        }
    }
}

private fun KmpDbConfigBuilder.configureKmpDbSchema(schema: DbSchema) {
    version = schema.version
    downgradePolicy = KmpDbDowngradePolicy.Throw
    for ([tableName, columns, primaryKeyCols, indexes] in schema.tables) {
        table(tableName) {
            for ([colName, colType, colNullable] in columns) {
                when (colType) {
                    DbColumnType.Text -> text(colName, nullable = colNullable)
                    DbColumnType.Integer -> integer(colName, nullable = colNullable)
                    DbColumnType.Real -> real(colName, nullable = colNullable)
                    DbColumnType.Blob -> blob(colName, nullable = colNullable)
                    DbColumnType.Boolean -> boolean(colName, nullable = colNullable)
                }
            }
            primaryKey(*primaryKeyCols.toTypedArray())
            for ([idxName, idxColumns, idxUnique] in indexes) {
                if (idxUnique) {
                    uniqueIndex(idxName, *idxColumns.toTypedArray())
                } else {
                    index(idxName, *idxColumns.toTypedArray())
                }
            }
        }
    }
}

private fun KmpDbFilterBuilder.applyDbFilter(filter: DbFilter, tableSchema: DbTableSchema) {
    when (filter) {
        is DbFilter.Eq -> filter.column eq filter.value.toRawValue()
        is DbFilter.NotEq -> filter.column neq filter.value.toRawValue()
        is DbFilter.Gt -> applyOrderingFilter(filter.column, filter.value) { col, v -> col gt v }
        is DbFilter.Gte -> applyOrderingFilter(filter.column, filter.value) { col, v -> col gte v }
        is DbFilter.Lt -> applyOrderingFilter(filter.column, filter.value) { col, v -> col lt v }
        is DbFilter.Lte -> applyOrderingFilter(filter.column, filter.value) { col, v -> col lte v }
        is DbFilter.Contains -> filter.column.contains(filter.substring, ignoreCase = filter.ignoreCase)
        is DbFilter.StartsWith -> filter.column.startsWith(filter.prefix, ignoreCase = filter.ignoreCase)
        is DbFilter.In -> filter.column isIn filter.values.mapNotNull { it.toRawValue() }
        is DbFilter.IsNull -> filter.column.isNull()
        is DbFilter.IsNotNull -> filter.column.isNotNull()
        is DbFilter.And -> applyAndFilter(filter.filters, tableSchema)
        is DbFilter.Or -> applyOrFilter(filter.filters, tableSchema)
    }
}

private inline fun KmpDbFilterBuilder.applyOrderingFilter(
    column: String,
    value: DbValue,
    op: KmpDbFilterBuilder.(String, Any) -> Unit,
) {
    val raw = value.toRawValue()
    if (raw == null) {
        column isIn emptyList()
    } else {
        op(column, raw)
    }
}

private fun KmpDbFilterBuilder.applyAndFilter(filters: List<DbFilter>, tableSchema: DbTableSchema) {
    if (filters.isEmpty()) {
        val anchor = tableSchema.primaryKey.first()
        not { anchor isIn emptyList() }
        return
    }
    and {
        for (child in filters) {
            applyDbFilter(child, tableSchema)
        }
    }
}

private fun KmpDbFilterBuilder.applyOrFilter(filters: List<DbFilter>, tableSchema: DbTableSchema) {
    if (filters.isEmpty()) {
        tableSchema.primaryKey.first() isIn emptyList()
        return
    }
    or {
        for (child in filters) {
            applyDbFilter(child, tableSchema)
        }
    }
}

private fun KmpDbValuesBuilder.populateRowValues(row: Map<String, DbValue>) {
    for ([column, value] in row) {
        put(column, value.toRawValue())
    }
}

private fun DbValue.toRawValue(): Any? = when (this) {
    is DbValue.Text -> value
    is DbValue.Int64 -> value
    is DbValue.Float64 -> value
    is DbValue.Bool -> value
    is DbValue.Bytes -> value.copyOf()
    DbValue.Null -> null
}

private fun DbValue.toNonNullKey(): Any =
    toRawValue() ?: throw IllegalArgumentException("Database primary key cannot be null")

private fun readCell(row: KmpDbRow, col: DbColumn): DbValue {
    if (row.isNull(col.name)) return DbValue.Null
    return when (col.type) {
        DbColumnType.Text -> row.getStringOrNull(col.name)?.let(DbValue::Text) ?: DbValue.Null
        DbColumnType.Integer -> row.getLongOrNull(col.name)?.let(DbValue::Int64) ?: DbValue.Null
        DbColumnType.Real -> row.getDoubleOrNull(col.name)?.let(DbValue::Float64) ?: DbValue.Null
        DbColumnType.Boolean -> row.getBooleanOrNull(col.name)?.let(DbValue::Bool) ?: DbValue.Null
        DbColumnType.Blob -> row.getBlobOrNull(col.name)?.let(DbValue::Bytes) ?: DbValue.Null
    }
}
