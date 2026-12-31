package dev.brahmkshatriya.echo.models

import dev.brahmkshatriya.echo.EchoModelDsl
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Column storage affinity supported by Echo-managed SQLite databases ([dev.brahmkshatriya.echo.dsl.EchoDatabase]).
 */
@Serializable
public enum class DbColumnType {
    Text,
    Integer,
    Real,
    Blob,
    Boolean,
}

/**
 * Column specification inside a [DbTableSchema].
 *
 * @property name Column identifier (valid SQLite identifier).
 * @property type Column data type.
 * @property nullable Whether `NULL` values are permitted in this column.
 */
@Serializable
public data class DbColumn(
    public val name: String,
    public val type: DbColumnType,
    public val nullable: Boolean = false,
)

/**
 * Secondary index specification inside a [DbTableSchema].
 *
 * @property name Unique index name within the database.
 * @property columns Ordered column names included in the index.
 * @property unique Whether the index enforces uniqueness.
 */
@Serializable
public data class DbIndex(
    public val name: String,
    public val columns: List<String>,
    public val unique: Boolean = false,
)

/**
 * Table definition inside a [DbSchema].
 *
 * @property name Table name.
 * @property columns Ordered column definitions.
 * @property primaryKey Ordered primary-key column names (must reference columns in [columns]).
 * @property indexes Optional secondary indexes.
 */
@Serializable
public data class DbTableSchema(
    public val name: String,
    public val columns: List<DbColumn>,
    public val primaryKey: List<String>,
    public val indexes: List<DbIndex> = emptyList(),
)

/**
 * Declarative schema passed to [EchoStorage.openDatabase][dev.brahmkshatriya.echo.dsl.EchoStorage.openDatabase].
 * Build with [dbSchema]; see [EchoDatabase][dev.brahmkshatriya.echo.dsl.EchoDatabase] for a complete example.
 *
 * @property version Monotonic schema version (defaults to `1`).
 * @property tables Tables ensured to exist when opening the database.
 * @see dbSchema
 * @see dev.brahmkshatriya.echo.dsl.EchoDatabase
 */
@Serializable
public data class DbSchema(
    public val version: Int = 1,
    public val tables: List<DbTableSchema>,
)

/**
 * Typed cell value stored in and returned from [dev.brahmkshatriya.echo.dsl.EchoDatabase].
 */
@Serializable
public sealed interface DbValue {
    @Serializable
    @SerialName("s")
    public data class Text(public val value: String) : DbValue

    @Serializable
    @SerialName("i")
    public data class Int64(public val value: Long) : DbValue

    @Serializable
    @SerialName("f")
    public data class Float64(public val value: Double) : DbValue

    @Serializable
    @SerialName("b")
    public data class Bool(public val value: Boolean) : DbValue

    @Serializable
    @SerialName("x")
    public data class Bytes(public val value: ByteArray) : DbValue {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Bytes && value.contentEquals(other.value))

        override fun hashCode(): Int = value.contentHashCode()
    }

    @Serializable
    @SerialName("n")
    public data object Null : DbValue
}

/** Returns the non-null [String] stored in [column], throwing if missing, null, or a different type. */
public fun Map<String, DbValue>.getString(column: String): String =
    getStringOrNull(column) ?: error("Missing or null Text column '$column'")

/** Returns the [String] stored in [column], or `null` when absent or [DbValue.Null]. */
public fun Map<String, DbValue>.getStringOrNull(column: String): String? = when (val v = this[column]) {
    null, DbValue.Null -> null
    is DbValue.Text -> v.value
    else -> error("Column '$column' is not Text: $v")
}

/** Returns the non-null [Long] stored in [column], throwing if missing, null, or a different type. */
public fun Map<String, DbValue>.getLong(column: String): Long =
    getLongOrNull(column) ?: error("Missing or null Int64 column '$column'")

/** Returns the [Long] stored in [column], or `null` when absent or [DbValue.Null]. */
public fun Map<String, DbValue>.getLongOrNull(column: String): Long? = when (val v = this[column]) {
    null, DbValue.Null -> null
    is DbValue.Int64 -> v.value
    else -> error("Column '$column' is not Int64: $v")
}

/** Returns the non-null [Double] stored in [column], throwing if missing, null, or a different type. */
public fun Map<String, DbValue>.getDouble(column: String): Double =
    getDoubleOrNull(column) ?: error("Missing or null Float64 column '$column'")

/** Returns the [Double] stored in [column], or `null` when absent or [DbValue.Null]. */
public fun Map<String, DbValue>.getDoubleOrNull(column: String): Double? = when (val v = this[column]) {
    null, DbValue.Null -> null
    is DbValue.Float64 -> v.value
    is DbValue.Int64 -> v.value.toDouble()
    else -> error("Column '$column' is not Float64: $v")
}

/** Returns the non-null [Boolean] stored in [column], throwing if missing, null, or a different type. */
public fun Map<String, DbValue>.getBoolean(column: String): Boolean =
    getBooleanOrNull(column) ?: error("Missing or null Bool column '$column'")

/** Returns the [Boolean] stored in [column], or `null` when absent or [DbValue.Null]. */
public fun Map<String, DbValue>.getBooleanOrNull(column: String): Boolean? = when (val v = this[column]) {
    null, DbValue.Null -> null
    is DbValue.Bool -> v.value
    is DbValue.Int64 -> v.value != 0L
    else -> error("Column '$column' is not Bool: $v")
}

/** Returns the non-null [ByteArray] stored in [column], throwing if missing, null, or a different type. */
public fun Map<String, DbValue>.getBytes(column: String): ByteArray =
    getBytesOrNull(column) ?: error("Missing or null Bytes column '$column'")

/** Returns the [ByteArray] stored in [column], or `null` when absent or [DbValue.Null]. */
public fun Map<String, DbValue>.getBytesOrNull(column: String): ByteArray? = when (val v = this[column]) {
    null, DbValue.Null -> null
    is DbValue.Bytes -> v.value
    else -> error("Column '$column' is not Bytes: $v")
}

/**
 * Structured, injection-safe predicate tree evaluated against rows of an [dev.brahmkshatriya.echo.dsl.EchoDatabase] table.
 */
@Serializable
public sealed interface DbFilter {
    @Serializable
    public data class Eq(public val column: String, public val value: DbValue) : DbFilter

    @Serializable
    public data class NotEq(public val column: String, public val value: DbValue) : DbFilter

    @Serializable
    public data class Gt(public val column: String, public val value: DbValue) : DbFilter

    @Serializable
    public data class Gte(public val column: String, public val value: DbValue) : DbFilter

    @Serializable
    public data class Lt(public val column: String, public val value: DbValue) : DbFilter

    @Serializable
    public data class Lte(public val column: String, public val value: DbValue) : DbFilter

    @Serializable
    public data class Contains(
        public val column: String,
        public val substring: String,
        public val ignoreCase: Boolean = true,
    ) : DbFilter

    @Serializable
    public data class StartsWith(
        public val column: String,
        public val prefix: String,
        public val ignoreCase: Boolean = true,
    ) : DbFilter

    @Serializable
    public data class In(public val column: String, public val values: List<DbValue>) : DbFilter

    @Serializable
    public data class IsNull(public val column: String) : DbFilter

    @Serializable
    public data class IsNotNull(public val column: String) : DbFilter

    @Serializable
    public data class And(public val filters: List<DbFilter>) : DbFilter

    @Serializable
    public data class Or(public val filters: List<DbFilter>) : DbFilter
}

/**
 * Sort clause inside a [DbQuery].
 *
 * @property column Column name to sort by.
 * @property ascending Sort ascending when `true`, descending when `false`.
 */
@Serializable
public data class DbOrderBy(
    public val column: String,
    public val ascending: Boolean = true,
)

/**
 * Structured table query executed by [dev.brahmkshatriya.echo.dsl.EchoDatabase.query] and
 * [dev.brahmkshatriya.echo.dsl.EchoDatabase.queryPage].
 *
 * @property table Target table name.
 * @property columns Optional subset of columns to project (`null` returns all columns).
 * @property filter Optional predicate filtering rows.
 * @property orderBy Optional sort clauses applied in order.
 * @property limit Optional maximum number of rows returned.
 * @property offset Optional number of matching rows to skip.
 */
@Serializable
public data class DbQuery(
    public val table: String,
    public val columns: List<String>? = null,
    public val filter: DbFilter? = null,
    public val orderBy: List<DbOrderBy> = emptyList(),
    public val limit: Int? = null,
    public val offset: Int? = null,
)

/**
 * Paginated query response combining the requested slice of [rows] with the matching [totalCount]
 * before `limit`/`offset` pagination.
 */
@Serializable
public data class DbPageResult(
    public val rows: List<Map<String, DbValue>> = emptyList(),
    public val totalCount: Long = 0L,
)

/**
 * Atomic write operation executed inside [dev.brahmkshatriya.echo.dsl.EchoDatabase.write].
 */
@Serializable
public sealed interface DbMutation {
    @Serializable
    @SerialName("put")
    public data class Put(
        public val table: String,
        public val row: Map<String, DbValue>,
    ) : DbMutation

    @Serializable
    @SerialName("putAll")
    public data class PutAll(
        public val table: String,
        public val rows: List<Map<String, DbValue>>,
    ) : DbMutation

    @Serializable
    @SerialName("upd")
    public data class UpdateByKey(
        public val table: String,
        public val key: DbValue,
        public val values: Map<String, DbValue>,
    ) : DbMutation

    @Serializable
    @SerialName("del")
    public data class DeleteByKey(
        public val table: String,
        public val key: DbValue,
    ) : DbMutation

    @Serializable
    @SerialName("delKeys")
    public data class DeleteByKeys(
        public val table: String,
        public val keys: List<DbValue>,
    ) : DbMutation

    @Serializable
    @SerialName("delWhere")
    public data class DeleteWhere(
        public val table: String,
        public val filter: DbFilter,
    ) : DbMutation

    @Serializable
    @SerialName("clr")
    public data class Clear(
        public val table: String,
    ) : DbMutation
}

/**
 * DSL builder configuring a single [DbTableSchema] inside [dbSchema].
 */
@EchoModelDsl
public class DbTableSchemaBuilder(private val name: String) {
    private val columns = mutableListOf<DbColumn>()
    private val primaryKeyCols = mutableListOf<String>()
    private val indexes = mutableListOf<DbIndex>()

    public fun column(name: String, type: DbColumnType, nullable: Boolean = false) {
        columns += DbColumn(name = name, type = type, nullable = nullable)
    }

    public fun text(name: String, nullable: Boolean = false) {
        column(name, DbColumnType.Text, nullable)
    }

    public fun integer(name: String, nullable: Boolean = false) {
        column(name, DbColumnType.Integer, nullable)
    }

    public fun real(name: String, nullable: Boolean = false) {
        column(name, DbColumnType.Real, nullable)
    }

    public fun blob(name: String, nullable: Boolean = false) {
        column(name, DbColumnType.Blob, nullable)
    }

    public fun boolean(name: String, nullable: Boolean = false) {
        column(name, DbColumnType.Boolean, nullable)
    }

    public fun primaryKey(vararg columns: String) {
        primaryKeyCols.clear()
        primaryKeyCols += columns
    }

    public fun index(name: String, vararg columns: String, unique: Boolean = false) {
        indexes += DbIndex(name = name, columns = columns.toList(), unique = unique)
    }

    public fun build(): DbTableSchema = DbTableSchema(
        name = name,
        columns = columns.toList(),
        primaryKey = primaryKeyCols.toList(),
        indexes = indexes.toList(),
    )
}

/**
 * DSL builder constructing a [DbSchema] via [dbSchema].
 */
@EchoModelDsl
public class DbSchemaBuilder(private val version: Int = 1) {
    private val tables = mutableListOf<DbTableSchema>()

    public fun table(name: String, block: DbTableSchemaBuilder.() -> Unit) {
        tables += DbTableSchemaBuilder(name).apply(block).build()
    }

    public fun build(): DbSchema = DbSchema(version = version, tables = tables.toList())
}

/**
 * Builds a declarative [DbSchema] using Kotlin DSL syntax.
 */
public fun dbSchema(version: Int = 1, block: DbSchemaBuilder.() -> Unit): DbSchema =
    DbSchemaBuilder(version).apply(block).build()

/**
 * DSL builder constructing a database row (`Map<String, DbValue>`) via [dbRow].
 */
@EchoModelDsl
public class DbRowBuilder {
    private val values = linkedMapOf<String, DbValue>()

    public fun put(column: String, value: DbValue) {
        values[column] = value
    }

    public fun put(column: String, value: String?) {
        values[column] = value?.let(DbValue::Text) ?: DbValue.Null
    }

    public fun put(column: String, value: Long?) {
        values[column] = value?.let(DbValue::Int64) ?: DbValue.Null
    }

    public fun put(column: String, value: Int?) {
        values[column] = value?.toLong()?.let(DbValue::Int64) ?: DbValue.Null
    }

    public fun put(column: String, value: Double?) {
        values[column] = value?.let(DbValue::Float64) ?: DbValue.Null
    }

    public fun put(column: String, value: Boolean?) {
        values[column] = value?.let(DbValue::Bool) ?: DbValue.Null
    }

    public fun put(column: String, value: ByteArray?) {
        values[column] = value?.let { DbValue.Bytes(it.copyOf()) } ?: DbValue.Null
    }

    public fun putNull(column: String) {
        values[column] = DbValue.Null
    }

    public fun text(column: String, value: String?) {
        put(column, value)
    }

    public fun int64(column: String, value: Long?) {
        put(column, value)
    }

    public fun float64(column: String, value: Double?) {
        put(column, value)
    }

    public fun bool(column: String, value: Boolean?) {
        put(column, value)
    }

    public fun bytes(column: String, value: ByteArray?) {
        put(column, value)
    }

    public fun build(): Map<String, DbValue> = values.toMap()
}

/**
 * Builds a row map (`Map<String, DbValue>`) using [DbRowBuilder].
 */
public fun dbRow(block: DbRowBuilder.() -> Unit): Map<String, DbValue> =
    DbRowBuilder().apply(block).build()

/**
 * DSL builder accumulating atomic [DbMutation] batches via [dbMutations] or `db.write { ... }`.
 */
@EchoModelDsl
public class DbMutationBuilder {
    private val mutations = mutableListOf<DbMutation>()

    public fun add(mutation: DbMutation) {
        mutations += mutation
    }

    public fun put(table: String, row: Map<String, DbValue>) {
        mutations += DbMutation.Put(table, row)
    }

    public fun put(table: String, block: DbRowBuilder.() -> Unit) {
        mutations += DbMutation.Put(table, dbRow(block))
    }

    public fun putAll(table: String, rows: List<Map<String, DbValue>>) {
        if (rows.isNotEmpty()) {
            mutations += DbMutation.PutAll(table, rows)
        }
    }

    public fun updateByKey(table: String, key: DbValue, values: Map<String, DbValue>) {
        mutations += DbMutation.UpdateByKey(table, key, values)
    }

    public fun updateByKey(table: String, key: DbValue, block: DbRowBuilder.() -> Unit) {
        mutations += DbMutation.UpdateByKey(table, key, dbRow(block))
    }

    public fun updateByKey(table: String, key: String, block: DbRowBuilder.() -> Unit) {
        mutations += DbMutation.UpdateByKey(table, DbValue.Text(key), dbRow(block))
    }

    public fun updateByKey(table: String, key: Long, block: DbRowBuilder.() -> Unit) {
        mutations += DbMutation.UpdateByKey(table, DbValue.Int64(key), dbRow(block))
    }

    public fun deleteByKey(table: String, key: DbValue) {
        mutations += DbMutation.DeleteByKey(table, key)
    }

    public fun deleteByKey(table: String, key: String) {
        mutations += DbMutation.DeleteByKey(table, DbValue.Text(key))
    }

    public fun deleteByKey(table: String, key: Long) {
        mutations += DbMutation.DeleteByKey(table, DbValue.Int64(key))
    }

    public fun deleteByKeys(table: String, keys: List<DbValue>) {
        if (keys.isNotEmpty()) {
            mutations += DbMutation.DeleteByKeys(table, keys)
        }
    }

    public fun deleteWhere(table: String, filter: DbFilter) {
        mutations += DbMutation.DeleteWhere(table, filter)
    }

    public fun clear(table: String) {
        mutations += DbMutation.Clear(table)
    }

    public fun build(): List<DbMutation> = mutations.toList()
}

/**
 * Builds a batch of [DbMutation] operations using [DbMutationBuilder].
 */
public fun dbMutations(block: DbMutationBuilder.() -> Unit): List<DbMutation> =
    DbMutationBuilder().apply(block).build()
