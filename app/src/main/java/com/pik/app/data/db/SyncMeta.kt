package com.pik.app.data.db

/**
 * deviceId written by MIGRATION_6_7 (and by the import of an old backup) on rows that existed before
 * the device had an id. LegacyDeviceIdClaimer replaces it with the real device id on the first
 * launch after the update, so the migration itself needs no access to DataStore.
 */
const val LEGACY_DEVICE_ID = "local"

/** Tables that hold user data and carry the sync metadata (uuid, updatedAt, deviceId, deleted) since version 7. */
val SYNC_TABLES = listOf(
    "accounts", "categories", "transactions", "budgets", "debts", "debt_entries",
    "recurring_rules", "import_items", "merchant_rules",
)
