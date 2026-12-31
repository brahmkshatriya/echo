package dev.brahmkshatriya.echo.dsl

import dev.brahmkshatriya.echo.models.DbColumn
import dev.brahmkshatriya.echo.models.DbColumnType
import dev.brahmkshatriya.echo.models.DbFilter
import dev.brahmkshatriya.echo.models.DbMutation
import dev.brahmkshatriya.echo.models.DbOrderBy
import dev.brahmkshatriya.echo.models.DbPageResult
import dev.brahmkshatriya.echo.models.DbQuery
import dev.brahmkshatriya.echo.models.DbSchema
import dev.brahmkshatriya.echo.models.DbTableSchema
import dev.brahmkshatriya.echo.models.DbValue
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private typealias TableRowStore = LinkedHashMap<List<DbValue>, Map<String, DbValue>>

private val SAFE_IN_MEMORY_SQL_IDENTIFIER = Regex("^[a-zA-Z_][a-zA-Z0-9_]{0,63}$")

private data class StagedTable(
    val tableSchema: DbTableSchema,
    val store: TableRowStore,
)

/**
 * Pure-Kotlin thread-safe in-memory [EchoDatabase] implementation backing headless hosts and
 * `EchoTestStorage`.
 *
 * Enforces the same core schema constraints as the SQLite-backed `KmpStorageEchoDatabase`:
 * monotonic [DbSchema.version], SQL identifier validation, unknown column checks, `nullable = false`
 * constraints, column type compatibility, and `unique = true` secondary indexes.
 */
public class InMemoryEchoDatabase(
    schema: DbSchema,
) : EchoDatabase {
    private val lock = Mutex()
    private var schemaVersion: Int = 0
    private val tableSchemas = linkedMapOf<String, DbTableSchema>()
    private val tables = linkedMapOf<String, TableRowStore>()

    init {
        registerSchemaLocked(schema)
    }

    internal suspend fun ensureSchema(updated: DbSchema) {
        lock.withLock {
            registerSchemaLocked(updated)
        }
    }

    private fun registerSchemaLocked(target: DbSchema) {
        validateInMemorySchema(target)
        if (schemaVersion > 0 && target.version < schemaVersion) {
            throw IllegalArgumentException(
                "Database schema downgrade from v$schemaVersion to v${target.version} is not allowed",
            )
        }
        schemaVersion = target.version
        for (table in target.tables) {
            tableSchemas[table.name] = table
            if (table.name !in tables) {
                tables[table.name] = linkedMapOf()
            }
        }
    }

    private fun requireTableSchemaLocked(table: String): DbTableSchema =
        tableSchemas[table] ?: throw IllegalArgumentException("Unknown database table '$table'")

    private fun requireSinglePrimaryKey(tableSchema: DbTableSchema): String {
        require(tableSchema.primaryKey.size == 1) {
            "Table '${tableSchema.name}' must have a single-column primary key for key operations"
        }
        return tableSchema.primaryKey[0]
    }

    override suspend fun get(table: String, key: DbValue): Map<String, DbValue>? = lock.withLock {
        val tableSchema = requireTableSchemaLocked(table)
        val pkColName = requireSinglePrimaryKey(tableSchema)
        val normalizedKey = coerceKeyValue(tableSchema, pkColName, key)
        val rows = tables[table] ?: return@withLock null
        rows[listOf(normalizedKey)]?.let(::cloneRow)
    }

    override suspend fun getByKeys(table: String, keys: List<DbValue>): List<Map<String, DbValue>> {
        if (keys.isEmpty()) return emptyList()
        return lock.withLock {
            val tableSchema = requireTableSchemaLocked(table)
            val pkColName = requireSinglePrimaryKey(tableSchema)
            val rows = tables[table] ?: return@withLock emptyList()
            keys.mapNotNull { key ->
                val normalizedKey = coerceKeyValue(tableSchema, pkColName, key)
                rows[listOf(normalizedKey)]?.let(::cloneRow)
            }
        }
    }

    override suspend fun query(query: DbQuery): List<Map<String, DbValue>> =
        queryPage(query).rows

    override suspend fun queryPage(query: DbQuery): DbPageResult = lock.withLock {
        val tableSchema = requireTableSchemaLocked(query.table)
        validateQueryColumns(tableSchema, query)
        val rows = tables[query.table]?.values.orEmpty()
        val matched = if (query.filter == null) {
            rows.toList()
        } else {
            rows.filter { matchesDbFilter(it, query.filter) }
        }
        val totalCount = matched.size.toLong()
        val sorted = sortRows(matched, query.orderBy)
        val paged = sliceRows(sorted, query.offset, query.limit)
        val projected = paged.map { row -> projectRow(row, query.columns) }
        DbPageResult(rows = projected, totalCount = totalCount)
    }

    override suspend fun count(table: String, filter: DbFilter?): Long = lock.withLock {
        val tableSchema = requireTableSchemaLocked(table)
        if (filter != null) validateFilterColumns(tableSchema, filter)
        val rows = tables[table]?.values.orEmpty()
        if (filter == null) {
            rows.size.toLong()
        } else {
            rows.count { matchesDbFilter(it, filter) }.toLong()
        }
    }

    override suspend fun write(mutations: List<DbMutation>) {
        if (mutations.isEmpty()) return
        lock.withLock {
            val staged = linkedMapOf<String, TableRowStore>()
            for (mutation in mutations) {
                applyMutationLocked(mutation, staged)
            }
            for ([tableName, updatedStore] in staged) {
                tables[tableName] = updatedStore
            }
        }
    }

    private fun stageTableLocked(
        table: String,
        staged: MutableMap<String, TableRowStore>,
    ): StagedTable {
        val tableSchema = requireTableSchemaLocked(table)
        val store = staged.getOrPut(table) {
            LinkedHashMap(tables[table].orEmpty())
        }
        return StagedTable(tableSchema = tableSchema, store = store)
    }

    private fun applyMutationLocked(
        mutation: DbMutation,
        staged: MutableMap<String, TableRowStore>,
    ) {
        when (mutation) {
            is DbMutation.Put -> {
                val (tableSchema, store) = stageTableLocked(mutation.table, staged)
                putRow(tableSchema, store, mutation.row)
            }

            is DbMutation.PutAll -> {
                val (tableSchema, store) = stageTableLocked(mutation.table, staged)
                for (row in mutation.rows) {
                    putRow(tableSchema, store, row)
                }
            }

            is DbMutation.UpdateByKey -> {
                val (tableSchema, store) = stageTableLocked(mutation.table, staged)
                updateRowByKey(tableSchema, store, mutation.key, mutation.values)
            }

            is DbMutation.DeleteByKey -> {
                val (tableSchema, store) = stageTableLocked(mutation.table, staged)
                val pkColName = requireSinglePrimaryKey(tableSchema)
                store.remove(listOf(coerceKeyValue(tableSchema, pkColName, mutation.key)))
            }

            is DbMutation.DeleteByKeys -> {
                val (tableSchema, store) = stageTableLocked(mutation.table, staged)
                val pkColName = requireSinglePrimaryKey(tableSchema)
                for (key in mutation.keys) {
                    store.remove(listOf(coerceKeyValue(tableSchema, pkColName, key)))
                }
            }

            is DbMutation.DeleteWhere -> {
                val (tableSchema, store) = stageTableLocked(mutation.table, staged)
                validateFilterColumns(tableSchema, mutation.filter)
                val toRemove = store.entries
                    .filter { matchesDbFilter(it.value, mutation.filter) }
                    .map { it.key }
                for (pk in toRemove) {
                    store.remove(pk)
                }
            }

            is DbMutation.Clear -> {
                stageTableLocked(mutation.table, staged).store.clear()
            }
        }
    }

    private fun putRow(
        tableSchema: DbTableSchema,
        store: TableRowStore,
        row: Map<String, DbValue>,
    ) {
        require(tableSchema.primaryKey.isNotEmpty()) {
            "Table '${tableSchema.name}' must declare at least one primary key column"
        }
        val normalized = normalizeRow(tableSchema, row)
        val pk = tableSchema.primaryKey.map { col -> normalized[col] ?: DbValue.Null }
        checkUniqueIndexes(tableSchema, store, newPk = pk, oldPk = null, normalized = normalized)
        store[pk] = normalized
    }

    private fun updateRowByKey(
        tableSchema: DbTableSchema,
        store: TableRowStore,
        key: DbValue,
        values: Map<String, DbValue>,
    ) {
        val pkColName = requireSinglePrimaryKey(tableSchema)
        val oldPk = listOf(coerceKeyValue(tableSchema, pkColName, key))
        val existing = store[oldPk] ?: return
        val merged = LinkedHashMap(existing)
        for ([column, value] in values) {
            merged[column] = cloneDbValue(value)
        }
        val normalized = normalizeRow(tableSchema, merged)
        val newPk = tableSchema.primaryKey.map { col -> normalized[col] ?: DbValue.Null }
        checkUniqueIndexes(tableSchema, store, newPk = newPk, oldPk = oldPk, normalized = normalized)
        if (newPk != oldPk) {
            store.remove(oldPk)
        }
        store[newPk] = normalized
    }
}

private fun validateInMemorySchema(schema: DbSchema) {
    require(schema.version >= 1) { "Database schema version must be >= 1, got ${schema.version}" }
    for (table in schema.tables) {
        validateSqlIdentifier(table.name, "table")
        val colNames = linkedSetOf<String>()
        for (col in table.columns) {
            validateSqlIdentifier(col.name, "column")
            require(colNames.add(col.name)) {
                "Duplicate column '${col.name}' in table '${table.name}'"
            }
        }
        require(table.primaryKey.isNotEmpty()) {
            "Table '${table.name}' must declare at least one primary key column"
        }
        for (pk in table.primaryKey) {
            validateSqlIdentifier(pk, "primaryKey column")
            require(pk in colNames) {
                "Primary key column '$pk' is not declared in table '${table.name}'"
            }
        }
        for (idx in table.indexes) {
            validateSqlIdentifier(idx.name, "index")
            require(idx.columns.isNotEmpty()) {
                "Index '${idx.name}' on table '${table.name}' must reference at least one column"
            }
            for (idxCol in idx.columns) {
                validateSqlIdentifier(idxCol, "index column")
                require(idxCol in colNames) {
                    "Index column '$idxCol' in index '${idx.name}' is not declared in table '${table.name}'"
                }
            }
        }
    }
}

private fun validateSqlIdentifier(name: String, kind: String) {
    require(SAFE_IN_MEMORY_SQL_IDENTIFIER.matches(name)) {
        "Invalid SQL $kind identifier '$name': must match ${SAFE_IN_MEMORY_SQL_IDENTIFIER.pattern}"
    }
}

private fun validateQueryColumns(tableSchema: DbTableSchema, query: DbQuery) {
    val colNames = tableSchema.columns.mapTo(hashSetOf()) { it.name }
    query.columns?.forEach { col ->
        require(col in colNames) { "Unknown column '$col' in table '${tableSchema.name}'" }
    }
    query.orderBy.forEach { order ->
        require(order.column in colNames) { "Unknown orderBy column '${order.column}' in table '${tableSchema.name}'" }
    }
    query.filter?.let { validateFilterColumns(tableSchema, it, colNames) }
}

private fun validateFilterColumns(
    tableSchema: DbTableSchema,
    filter: DbFilter,
    colNames: Set<String> = tableSchema.columns.mapTo(hashSetOf()) { it.name },
) {
    when (filter) {
        is DbFilter.Eq -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.NotEq -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.Gt -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.Gte -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.Lt -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.Lte -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.Contains -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.StartsWith -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.In -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.IsNull -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.IsNotNull -> require(filter.column in colNames) { "Unknown filter column '${filter.column}' in table '${tableSchema.name}'" }
        is DbFilter.And -> filter.filters.forEach { validateFilterColumns(tableSchema, it, colNames) }
        is DbFilter.Or -> filter.filters.forEach { validateFilterColumns(tableSchema, it, colNames) }
    }
}

private fun coerceKeyValue(tableSchema: DbTableSchema, pkColName: String, key: DbValue): DbValue {
    require(key !is DbValue.Null) { "Database key cannot be null for table '${tableSchema.name}'" }
    val col = tableSchema.columns.firstOrNull { it.name == pkColName } ?: return cloneDbValue(key)
    return validateAndNormalizeCell(tableSchema.name, col, isPrimaryKey = true, value = key)
}

private fun checkUniqueIndexes(
    tableSchema: DbTableSchema,
    store: TableRowStore,
    newPk: List<DbValue>,
    oldPk: List<DbValue>?,
    normalized: Map<String, DbValue>,
) {
    for (index in tableSchema.indexes) {
        if (!index.unique) continue
        val candidateTuple = index.columns.map { col -> normalized[col] ?: DbValue.Null }
        // SQLite treats NULL values as distinct for UNIQUE constraints.
        if (candidateTuple.any { it is DbValue.Null }) continue
        for ([existingPk, existingRow] in store) {
            if (existingPk == newPk || existingPk == oldPk) continue
            val existingTuple = index.columns.map { col -> existingRow[col] ?: DbValue.Null }
            if (existingTuple.size == candidateTuple.size &&
                existingTuple.indices.all { i -> dbValuesEqual(existingTuple[i], candidateTuple[i]) }
            ) {
                throw IllegalStateException(
                    "UNIQUE constraint failed: ${tableSchema.name}(${index.columns.joinToString(", ")}) [index '${index.name}']",
                )
            }
        }
    }
}

private fun validateAndNormalizeCell(
    tableName: String,
    col: DbColumn,
    isPrimaryKey: Boolean,
    value: DbValue,
): DbValue {
    if (value is DbValue.Null) {
        if (!col.nullable || isPrimaryKey) {
            throw IllegalArgumentException(
                "Column '${col.name}' in table '$tableName' cannot be null",
            )
        }
        return DbValue.Null
    }
    return when (col.type) {
        DbColumnType.Text -> {
            require(value is DbValue.Text) {
                "Column '${col.name}' in table '$tableName' expects Text, got ${value::class.simpleName}"
            }
            value
        }
        DbColumnType.Integer -> {
            require(value is DbValue.Int64) {
                "Column '${col.name}' in table '$tableName' expects Integer (Int64), got ${value::class.simpleName}"
            }
            value
        }
        DbColumnType.Real -> when (value) {
            is DbValue.Float64 -> value
            is DbValue.Int64 -> DbValue.Float64(value.value.toDouble())
            else -> throw IllegalArgumentException(
                "Column '${col.name}' in table '$tableName' expects Real (Float64), got ${value::class.simpleName}",
            )
        }
        DbColumnType.Blob -> {
            require(value is DbValue.Bytes) {
                "Column '${col.name}' in table '$tableName' expects Blob (Bytes), got ${value::class.simpleName}"
            }
            DbValue.Bytes(value.value.copyOf())
        }
        DbColumnType.Boolean -> when (value) {
            is DbValue.Bool -> value
            is DbValue.Int64 -> DbValue.Bool(value.value != 0L)
            else -> throw IllegalArgumentException(
                "Column '${col.name}' in table '$tableName' expects Boolean, got ${value::class.simpleName}",
            )
        }
    }
}

private fun normalizeRow(
    tableSchema: DbTableSchema,
    row: Map<String, DbValue>,
): Map<String, DbValue> {
    val columnsByName = tableSchema.columns.associateBy { it.name }
    for (column in row.keys) {
        require(column in columnsByName) {
            "Unknown column '$column' in table '${tableSchema.name}'"
        }
    }
    val pkSet = tableSchema.primaryKey.toSet()
    val result = LinkedHashMap<String, DbValue>(tableSchema.columns.size)
    for (col in tableSchema.columns) {
        val raw = row[col.name] ?: DbValue.Null
        result[col.name] = validateAndNormalizeCell(
            tableName = tableSchema.name,
            col = col,
            isPrimaryKey = col.name in pkSet,
            value = raw,
        )
    }
    return result
}

private fun projectRow(
    row: Map<String, DbValue>,
    columns: List<String>?,
): Map<String, DbValue> {
    if (columns == null) return cloneRow(row)
    val result = LinkedHashMap<String, DbValue>(columns.size)
    for (column in columns) {
        result[column] = cloneDbValue(row[column] ?: DbValue.Null)
    }
    return result
}

private fun cloneRow(row: Map<String, DbValue>): Map<String, DbValue> {
    val copy = LinkedHashMap<String, DbValue>(row.size)
    for ([column, value] in row) {
        copy[column] = cloneDbValue(value)
    }
    return copy
}

private fun cloneDbValue(value: DbValue): DbValue = when (value) {
    is DbValue.Bytes -> DbValue.Bytes(value.value.copyOf())
    else -> value
}

private fun sortRows(
    rows: List<Map<String, DbValue>>,
    orderBy: List<DbOrderBy>,
): List<Map<String, DbValue>> {
    if (orderBy.isEmpty() || rows.size <= 1) return rows
    return rows.sortedWith { a, b -> compareRows(a, b, orderBy) }
}

private fun compareRows(
    a: Map<String, DbValue>,
    b: Map<String, DbValue>,
    orderBy: List<DbOrderBy>,
): Int {
    for ([column, ascending] in orderBy) {
        val va = a[column] ?: DbValue.Null
        val vb = b[column] ?: DbValue.Null
        val cmp = compareDbValuesForSort(va, vb)
        if (cmp != 0) {
            return if (ascending) cmp else -cmp
        }
    }
    return 0
}

private fun sliceRows(
    rows: List<Map<String, DbValue>>,
    offset: Int?,
    limit: Int?,
): List<Map<String, DbValue>> {
    val start = (offset ?: 0).coerceAtLeast(0)
    if (start >= rows.size) return emptyList()
    if (limit == null) {
        return if (start == 0) rows else rows.subList(start, rows.size)
    }
    val safeLimit = limit.coerceAtLeast(0)
    val end = (start + safeLimit).coerceAtMost(rows.size)
    return rows.subList(start, end)
}

private fun matchesDbFilter(row: Map<String, DbValue>, filter: DbFilter): Boolean {
    return when (filter) {
        is DbFilter.Eq -> matchesEq(row[filter.column] ?: DbValue.Null, filter.value)
        is DbFilter.NotEq -> matchesNotEq(row[filter.column] ?: DbValue.Null, filter.value)
        is DbFilter.Gt -> compareNonNull(row[filter.column] ?: DbValue.Null, filter.value)?.let { it > 0 } ?: false
        is DbFilter.Gte -> compareNonNull(row[filter.column] ?: DbValue.Null, filter.value)?.let { it >= 0 } ?: false
        is DbFilter.Lt -> compareNonNull(row[filter.column] ?: DbValue.Null, filter.value)?.let { it < 0 } ?: false
        is DbFilter.Lte -> compareNonNull(row[filter.column] ?: DbValue.Null, filter.value)?.let { it <= 0 } ?: false
        is DbFilter.Contains -> {
            val text = (row[filter.column] as? DbValue.Text)?.value ?: return false
            text.contains(filter.substring, ignoreCase = filter.ignoreCase)
        }
        is DbFilter.StartsWith -> {
            val text = (row[filter.column] as? DbValue.Text)?.value ?: return false
            text.startsWith(filter.prefix, ignoreCase = filter.ignoreCase)
        }
        is DbFilter.In -> {
            val actual = row[filter.column] ?: DbValue.Null
            if (actual is DbValue.Null || filter.values.isEmpty()) return false
            filter.values.any { it !is DbValue.Null && dbValuesEqual(actual, it) }
        }
        is DbFilter.IsNull -> (row[filter.column] ?: DbValue.Null) is DbValue.Null
        is DbFilter.IsNotNull -> (row[filter.column] ?: DbValue.Null) !is DbValue.Null
        is DbFilter.And -> filter.filters.all { matchesDbFilter(row, it) }
        is DbFilter.Or -> filter.filters.any { matchesDbFilter(row, it) }
    }
}

private fun matchesEq(actual: DbValue, expected: DbValue): Boolean = when {
    expected is DbValue.Null -> actual is DbValue.Null
    actual is DbValue.Null -> false
    else -> dbValuesEqual(actual, expected)
}

private fun matchesNotEq(actual: DbValue, expected: DbValue): Boolean = when {
    expected is DbValue.Null -> actual !is DbValue.Null
    actual is DbValue.Null -> false
    else -> !dbValuesEqual(actual, expected)
}

private fun dbValuesEqual(a: DbValue, b: DbValue): Boolean = when {
    a is DbValue.Text && b is DbValue.Text -> a.value == b.value
    a is DbValue.Int64 && b is DbValue.Int64 -> a.value == b.value
    a is DbValue.Float64 && b is DbValue.Float64 -> a.value == b.value
    a is DbValue.Bool && b is DbValue.Bool -> a.value == b.value
    a is DbValue.Bytes && b is DbValue.Bytes -> a.value.contentEquals(b.value)
    a is DbValue.Null && b is DbValue.Null -> true
    isNumericOrBool(a) && isNumericOrBool(b) -> compareNumericOrBool(a, b) == 0
    else -> false
}

private fun compareNonNull(a: DbValue, b: DbValue): Int? {
    if (a is DbValue.Null || b is DbValue.Null) return null
    return compareDbValuesForSort(a, b)
}

private fun compareDbValuesForSort(a: DbValue, b: DbValue): Int {
    if (a is DbValue.Null && b is DbValue.Null) return 0
    if (a is DbValue.Null) return -1
    if (b is DbValue.Null) return 1
    return when {
        isNumericOrBool(a) && isNumericOrBool(b) -> compareNumericOrBool(a, b)
        a is DbValue.Text && b is DbValue.Text -> a.value.compareTo(b.value)
        a is DbValue.Bytes && b is DbValue.Bytes -> compareByteArrays(a.value, b.value)
        else -> storageRank(a).compareTo(storageRank(b))
    }
}

private fun isNumericOrBool(value: DbValue): Boolean =
    value is DbValue.Int64 || value is DbValue.Float64 || value is DbValue.Bool

private fun compareNumericOrBool(a: DbValue, b: DbValue): Int {
    if (a is DbValue.Int64 && b is DbValue.Int64) return a.value.compareTo(b.value)
    if (a is DbValue.Bool && b is DbValue.Bool) return a.value.compareTo(b.value)
    if (a is DbValue.Bool && b is DbValue.Int64) return (if (a.value) 1L else 0L).compareTo(b.value)
    if (a is DbValue.Int64 && b is DbValue.Bool) return a.value.compareTo(if (b.value) 1L else 0L)
    return toDoubleValue(a).compareTo(toDoubleValue(b))
}

private fun toDoubleValue(value: DbValue): Double = when (value) {
    is DbValue.Float64 -> value.value
    is DbValue.Int64 -> value.value.toDouble()
    is DbValue.Bool -> if (value.value) 1.0 else 0.0
    else -> 0.0
}

private fun storageRank(value: DbValue): Int = when (value) {
    DbValue.Null -> 0
    is DbValue.Int64, is DbValue.Float64, is DbValue.Bool -> 1
    is DbValue.Text -> 2
    is DbValue.Bytes -> 3
}

private fun compareByteArrays(a: ByteArray, b: ByteArray): Int {
    val minLen = minOf(a.size, b.size)
    for (i in 0 until minLen) {
        val diff = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
        if (diff != 0) return diff
    }
    return a.size.compareTo(b.size)
}
