package com.pik.app.domain

/**
 * The categories a new install starts with, with a fixed uuid each. The uuid depends only on the entry's [number],
 * never on the language or the device, so two installs that seed the defaults create the same records and sync
 * merges them by uuid instead of showing every category twice. Never renumber or reuse a number.
 */
object DefaultCategoryCatalog {
    class Entry(
        val number: Int,
        val kind: CategoryKind,
        val en: String,
        val it: String,
        val icon: String,
        val color: String,
        val sortOrder: Int,
    ) {
        val uuid: String get() = uuidOf(number)
    }

    /** Seeded records are stamped with this updatedAt, so that any real edit or deletion on any device wins over a seed. */
    const val SEED_UPDATED_AT = 1L

    fun uuidOf(number: Int): String = "de7a0c47-ca7e-4000-8000-" + number.toString().padStart(12, '0')

    private fun e(n: Int, kind: CategoryKind, order: Int, en: String, it: String, icon: String, color: String) =
        Entry(n, kind, en, it, icon, color, order)

    val entries: List<Entry> = listOf(
        e(1, CategoryKind.EXPENSE, 0, "Groceries", "Spesa", "cart", "mint"),
        e(2, CategoryKind.EXPENSE, 1, "Eating out", "Ristoranti", "restaurant", "orange"),
        e(3, CategoryKind.EXPENSE, 2, "Coffee", "Caffè", "coffee", "amber"),
        e(4, CategoryKind.EXPENSE, 3, "Transport", "Trasporti", "bus", "blue"),
        e(5, CategoryKind.EXPENSE, 4, "Rent", "Affitto", "home", "violet"),
        e(6, CategoryKind.EXPENSE, 5, "Bills & utilities", "Bollette e utenze", "bills", "teal"),
        e(7, CategoryKind.EXPENSE, 6, "Shopping", "Shopping", "bag", "pink"),
        e(8, CategoryKind.EXPENSE, 7, "Health", "Salute", "health", "coral"),
        e(9, CategoryKind.EXPENSE, 8, "Entertainment", "Svago", "movie", "violet"),
        e(10, CategoryKind.EXPENSE, 9, "Subscriptions", "Abbonamenti", "subscriptions", "blue"),
        e(11, CategoryKind.EXPENSE, 10, "Gifts", "Regali", "gift", "pink"),
        e(12, CategoryKind.EXPENSE, 11, "Other", "Altro", "other", "slate"),
        e(101, CategoryKind.INCOME, 0, "Salary", "Stipendio", "salary", "lime"),
        e(102, CategoryKind.INCOME, 1, "Refund", "Rimborso", "refund", "teal"),
        e(103, CategoryKind.INCOME, 2, "Gift received", "Regalo ricevuto", "redeem", "pink"),
        e(104, CategoryKind.INCOME, 3, "Other income", "Altre entrate", "income", "slate"),
    )
}
