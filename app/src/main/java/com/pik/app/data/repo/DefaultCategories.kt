package com.pik.app.data.repo

import com.pik.app.data.db.CategoryEntity
import com.pik.app.domain.DefaultCategoryCatalog
import java.util.Locale

/**
 * The categories a new install starts with. They are seeded once, in the device language at that
 * moment (Italian names when the language is Italian, English otherwise). Existing categories are
 * never renamed when the language changes: they belong to the user. Every default has a fixed uuid
 * ([DefaultCategoryCatalog]) so that installs never create two copies of it when they sync.
 */
object DefaultCategories {
    /** The default categories with names in the language of [locale] (Italian or English). */
    fun forLocale(locale: Locale = Locale.getDefault()): List<CategoryEntity> {
        val italian = locale.language == "it"
        return DefaultCategoryCatalog.entries.map { d ->
            CategoryEntity(
                name = if (italian) d.it else d.en,
                kind = d.kind,
                colorKey = d.color,
                iconKey = d.icon,
                sortOrder = d.sortOrder,
                uuid = d.uuid,
                updatedAt = DefaultCategoryCatalog.SEED_UPDATED_AT,
            )
        }
    }
}
