package com.ultimatepro.ui.estimates

/**
 * David's 103 (2026-12-14): a percentage discount follows the estimate / invoice. Its percent is
 * kept on the discount line (discount_percent) and its dollars are worked out again from the
 * labor + materials whenever a line or price changes, up or down. A fixed $ discount keeps its
 * amount. Older lines (no discount_percent) count as a percentage when the name ends in "(N%)".
 * Same rules as the server (backend utils/discounts.js) and web (lib/discounts.js).
 */
object DiscountMath {
    private val PCT_IN_NAME = Regex("""\((\d+(?:\.\d+)?)%\)\s*$""")

    /** The percent of a discount line, or null for a fixed $ discount / a non-discount line. */
    fun percentOf(itemType: String, name: String, explicit: Double?): Double? {
        if (itemType.lowercase() != "discount") return null
        if (explicit != null) return explicit.takeIf { it > 0.0 }
        return PCT_IN_NAME.find(name)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    fun round2(d: Double) = Math.round(d * 100.0) / 100.0

    /** Re-work every percentage discount in the list from its labor + materials. */
    fun apply(items: List<EditableLineItem>): List<EditableLineItem> {
        if (items.none { it.item_type == "discount" }) return items
        val base = items.filter { it.item_type != "discount" }.sumOf { it.total }
        return items.map { li ->
            val p = percentOf(li.item_type, li.name, li.discount_percent) ?: return@map li
            val d = round2(base * p / 100.0)
            if (li.discount_percent == p && li.unit_price == d && li.quantity == 1.0) li
            else li.copy(discount_percent = p, unit_price = d, quantity = 1.0)
        }
    }
}
