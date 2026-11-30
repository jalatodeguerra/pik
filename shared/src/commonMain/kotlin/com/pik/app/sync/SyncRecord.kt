package com.pik.app.sync

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * One record of one table as it travels between devices. [fields] holds the table specific columns; foreign keys
 * are the uuids of the referenced records (never the local Long ids). A deleted record (tombstone) keeps its fields.
 */
data class SyncRecord(
    val table: String,
    val uuid: String,
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean,
    val fields: JsonObject = JsonObject(emptyMap()),
)

/** The conflict rule: the newest change wins, and a tie goes to the larger device id (string compare). */
object SyncMerge {
    fun incomingWins(incomingUpdatedAt: Long, incomingDeviceId: String, localUpdatedAt: Long, localDeviceId: String): Boolean =
        incomingUpdatedAt > localUpdatedAt ||
            (incomingUpdatedAt == localUpdatedAt && incomingDeviceId > localDeviceId)

    /** The record that wins when [a] and [b] describe the same uuid. */
    fun winner(a: SyncRecord, b: SyncRecord): SyncRecord =
        if (incomingWins(b.updatedAt, b.deviceId, a.updatedAt, a.deviceId)) b else a
}

/** A foreign key inside [SyncRecord.fields]. [hard] references must resolve; soft ones are dropped when unknown. */
data class SyncRef(val field: String, val table: String, val hard: Boolean)

/** Which tables sync, in the order in which they must be applied (parents before children), and their references. */
object SyncSchema {
    const val ACCOUNTS = "accounts"
    const val CATEGORIES = "categories"
    const val DEBTS = "debts"
    const val DEBT_ENTRIES = "debt_entries"
    const val BUDGETS = "budgets"
    const val RECURRING_RULES = "recurring_rules"
    const val TRANSACTIONS = "transactions"
    const val IMPORT_ITEMS = "import_items"
    const val MERCHANT_RULES = "merchant_rules"

    val ORDER: List<String> = listOf(
        ACCOUNTS, CATEGORIES, DEBTS, DEBT_ENTRIES, BUDGETS, RECURRING_RULES, TRANSACTIONS, IMPORT_ITEMS, MERCHANT_RULES,
    )

    val REFS: Map<String, List<SyncRef>> = mapOf(
        ACCOUNTS to emptyList(),
        CATEGORIES to emptyList(),
        DEBTS to emptyList(),
        DEBT_ENTRIES to listOf(SyncRef("debtUuid", DEBTS, hard = true)),
        BUDGETS to listOf(SyncRef("categoryUuid", CATEGORIES, hard = true)),
        RECURRING_RULES to listOf(
            SyncRef("accountUuid", ACCOUNTS, hard = true),
            SyncRef("categoryUuid", CATEGORIES, hard = true),
            SyncRef("debtUuid", DEBTS, hard = true),
        ),
        TRANSACTIONS to listOf(
            SyncRef("accountUuid", ACCOUNTS, hard = true),
            SyncRef("toAccountUuid", ACCOUNTS, hard = true),
            SyncRef("categoryUuid", CATEGORIES, hard = true),
            SyncRef("debtUuid", DEBTS, hard = true),
            SyncRef("recurringUuid", RECURRING_RULES, hard = false),
        ),
        IMPORT_ITEMS to listOf(
            SyncRef("accountUuid", ACCOUNTS, hard = true),
            SyncRef("transferAccountUuid", ACCOUNTS, hard = false),
            SyncRef("suggestedCategoryUuid", CATEGORIES, hard = false),
            SyncRef("transactionUuid", TRANSACTIONS, hard = false),
        ),
        MERCHANT_RULES to listOf(SyncRef("categoryUuid", CATEGORIES, hard = true)),
    )

    fun orderOf(table: String): Int = ORDER.indexOf(table)
}

// ---- small helpers to read and write [SyncRecord.fields] ----

fun JsonObject.str(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: throw SyncFormatException("Missing field $key")

fun JsonObject.strOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

fun JsonObject.long(key: String): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: throw SyncFormatException("Missing field $key")

fun JsonObject.longOrNull(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull

fun JsonObject.int(key: String): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: throw SyncFormatException("Missing field $key")

fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull

fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: throw SyncFormatException("Missing field $key")

/** Builds a fields object; null values are written as JSON null so the key is always present. */
class SyncFieldsBuilder {
    private val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
    fun put(key: String, value: String?) { map[key] = if (value == null) JsonNull else JsonPrimitive(value) }
    fun put(key: String, value: Long?) { map[key] = if (value == null) JsonNull else JsonPrimitive(value) }
    fun put(key: String, value: Int?) { map[key] = if (value == null) JsonNull else JsonPrimitive(value) }
    fun put(key: String, value: Boolean) { map[key] = JsonPrimitive(value) }
    fun build(): JsonObject = JsonObject(map)
}

fun syncFields(block: SyncFieldsBuilder.() -> Unit): JsonObject = SyncFieldsBuilder().apply(block).build()
