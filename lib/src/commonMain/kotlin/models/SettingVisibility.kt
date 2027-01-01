package dev.brahmkshatriya.echo.models

import dev.brahmkshatriya.echo.dsl.EchoSettingCodec

/**
 * Evaluates this [SettingCondition] against live persisted [values] (encoded with
 * [EchoSettingCodec]), falling back to declared defaults from [schema] whenever a referenced key
 * has not been explicitly written yet.
 */
public fun SettingCondition.evaluate(
    values: Map<String, String>,
    schema: List<SettingSchemaItem> = emptyList(),
): Boolean = evaluateWithIndex(values, indexLeafSettingDefaults(schema))

/**
 * Returns `true` when this [SettingSchemaItem] has no [SettingSchemaItem.visibleWhen] condition or
 * its condition evaluates to `true` for [values] and [rootSchema].
 */
public fun SettingSchemaItem.isVisible(
    values: Map<String, String>,
    rootSchema: List<SettingSchemaItem> = emptyList(),
): Boolean = visibleWhen?.evaluate(values, rootSchema) ?: true

/**
 * Returns a copy of this [SettingSchemaItem] tree containing only items whose
 * [SettingSchemaItem.visibleWhen] predicates hold for [values].
 *
 * Defaults for unset keys are resolved against [rootSchema] (defaults to `this`, or pass the full
 * extension schema when filtering a nested [SettingSchemaItem.Page.items] list). Empty
 * [SettingSchemaItem.Category] containers whose children are all hidden are omitted automatically.
 */
public fun List<SettingSchemaItem>.filterVisible(
    values: Map<String, String>,
    rootSchema: List<SettingSchemaItem> = this,
): List<SettingSchemaItem> {
    if (isEmpty()) return emptyList()
    val index = indexLeafSettingDefaults(rootSchema)
    return filterVisibleWithIndex(values, index)
}

private fun List<SettingSchemaItem>.filterVisibleWithIndex(
    values: Map<String, String>,
    index: Map<String, SettingSchemaItem>,
): List<SettingSchemaItem> = buildList(size) {
    for (item in this@filterVisibleWithIndex) {
        val condition = item.visibleWhen
        if (condition != null && !condition.evaluateWithIndex(values, index)) {
            continue
        }
        when (item) {
            is SettingSchemaItem.Category -> {
                val visibleChildren = item.items.filterVisibleWithIndex(values, index)
                if (visibleChildren.isNotEmpty()) {
                    add(item.copy(items = visibleChildren))
                }
            }

            is SettingSchemaItem.Page -> {
                val visibleChildren = item.items.filterVisibleWithIndex(values, index)
                add(item.copy(items = visibleChildren))
            }

            is SettingSchemaItem.Switch,
            is SettingSchemaItem.Text,
            is SettingSchemaItem.Slider,
            is SettingSchemaItem.Choice,
            is SettingSchemaItem.MultiChoice,
            is SettingSchemaItem.ExtensionPicker,
            is SettingSchemaItem.Action,
            is SettingSchemaItem.Custom,
            -> add(item)
        }
    }
}

private fun indexLeafSettingDefaults(
    schema: List<SettingSchemaItem>,
): Map<String, SettingSchemaItem> {
    if (schema.isEmpty()) return emptyMap()
    val index = hashMapOf<String, SettingSchemaItem>()
    fun walk(items: List<SettingSchemaItem>) {
        for (item in items) {
            when (item) {
                is SettingSchemaItem.Category -> walk(item.items)
                is SettingSchemaItem.Page -> walk(item.items)
                is SettingSchemaItem.Switch,
                is SettingSchemaItem.Text,
                is SettingSchemaItem.Slider,
                is SettingSchemaItem.Choice,
                is SettingSchemaItem.MultiChoice,
                is SettingSchemaItem.ExtensionPicker,
                -> if (item.key !in index) index[item.key] = item

                is SettingSchemaItem.Action,
                is SettingSchemaItem.Custom,
                -> Unit
            }
        }
    }
    walk(schema)
    return index
}

private fun SettingCondition.evaluateWithIndex(
    values: Map<String, String>,
    index: Map<String, SettingSchemaItem>,
): Boolean = when (this) {
    is SettingCondition.Equals -> resolveEffectiveRaw(key, values, index) == value
    is SettingCondition.NotEquals -> resolveEffectiveRaw(key, values, index) != value
    is SettingCondition.In -> resolveEffectiveRaw(key, values, index)?.let { it in this.values } == true
    is SettingCondition.Contains -> evaluateContains(key, value, values, index)
    is SettingCondition.NotEmpty -> evaluateNotEmpty(key, values, index)
    is SettingCondition.GreaterThan -> resolveEffectiveLong(key, values, index)?.let { it > value } == true
    is SettingCondition.GreaterOrEqual -> resolveEffectiveLong(key, values, index)?.let { it >= value } == true
    is SettingCondition.LessThan -> resolveEffectiveLong(key, values, index)?.let { it < value } == true
    is SettingCondition.LessOrEqual -> resolveEffectiveLong(key, values, index)?.let { it <= value } == true
    is SettingCondition.Not -> !condition.evaluateWithIndex(values, index)
    is SettingCondition.All -> conditions.all { it.evaluateWithIndex(values, index) }
    is SettingCondition.Any -> conditions.any { it.evaluateWithIndex(values, index) }
}

private fun resolveEffectiveRaw(
    key: String,
    values: Map<String, String>,
    index: Map<String, SettingSchemaItem>,
): String? = values[key] ?: defaultRawFor(index[key])

private fun resolveEffectiveLong(
    key: String,
    values: Map<String, String>,
    index: Map<String, SettingSchemaItem>,
): Long? = resolveEffectiveRaw(key, values, index)?.trim()?.toLongOrNull()

private fun evaluateContains(
    key: String,
    expected: String,
    values: Map<String, String>,
    index: Map<String, SettingSchemaItem>,
): Boolean {
    val schemaItem = index[key]
    val raw = values[key]
    if (schemaItem is SettingSchemaItem.MultiChoice || schemaItem is SettingSchemaItem.ExtensionPicker) {
        val set = raw?.let(EchoSettingCodec::decodeStringSet) ?: defaultSetFor(schemaItem)
        return expected in set
    }
    val effective = raw ?: defaultRawFor(schemaItem) ?: return false
    if (schemaItem == null && effective.startsWith('[')) {
        EchoSettingCodec.decodeStringSet(effective)?.let { return expected in it }
    }
    return expected in effective
}

private fun evaluateNotEmpty(
    key: String,
    values: Map<String, String>,
    index: Map<String, SettingSchemaItem>,
): Boolean {
    val schemaItem = index[key]
    val raw = values[key]
    return when (schemaItem) {
        is SettingSchemaItem.MultiChoice,
        is SettingSchemaItem.ExtensionPicker,
        -> (raw?.let(EchoSettingCodec::decodeStringSet) ?: defaultSetFor(schemaItem)).isNotEmpty()

        is SettingSchemaItem.Switch -> raw?.let(EchoSettingCodec::decodeBoolean) ?: schemaItem.default

        else -> {
            val effective = raw ?: defaultRawFor(schemaItem) ?: return false
            if (schemaItem == null && effective.startsWith('[')) {
                EchoSettingCodec.decodeStringSet(effective)?.let { return it.isNotEmpty() }
            }
            effective.isNotBlank()
        }
    }
}

private fun defaultRawFor(item: SettingSchemaItem?): String? = when (item) {
    is SettingSchemaItem.Switch -> EchoSettingCodec.encodeBoolean(item.default)
    is SettingSchemaItem.Text -> EchoSettingCodec.encodeString(item.default)
    is SettingSchemaItem.Slider -> EchoSettingCodec.encodeInt(item.default)
    is SettingSchemaItem.Choice -> EchoSettingCodec.encodeString(item.default)
    is SettingSchemaItem.MultiChoice -> EchoSettingCodec.encodeStringSet(item.default)
    is SettingSchemaItem.ExtensionPicker -> EchoSettingCodec.encodeStringSet(item.default)
    is SettingSchemaItem.Action,
    is SettingSchemaItem.Category,
    is SettingSchemaItem.Custom,
    is SettingSchemaItem.Page,
    null,
    -> null
}

private fun defaultSetFor(item: SettingSchemaItem): Set<String> = when (item) {
    is SettingSchemaItem.MultiChoice -> item.default
    is SettingSchemaItem.ExtensionPicker -> item.default
    else -> emptySet()
}
