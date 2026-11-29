package com.foxnet.app.ui.perappvpn

import java.text.Collator
import java.util.Locale

/** Alphabetical order is independent of switches and the device's current language. */
internal object AppLabelOrder {
    private val collator = ThreadLocal.withInitial {
        Collator.getInstance(Locale("ru", "RU")).apply { strength = Collator.SECONDARY }
    }

    private fun group(label: String): Int {
        val value = label.trimStart()
        if (value.isEmpty()) return 2
        return when (Character.UnicodeScript.of(value.codePointAt(0))) {
            Character.UnicodeScript.CYRILLIC -> 0
            Character.UnicodeScript.LATIN -> 1
            else -> 2
        }
    }

    fun compare(left: String, leftPackage: String, right: String, rightPackage: String): Int {
        val groupOrder = group(left).compareTo(group(right))
        if (groupOrder != 0) return groupOrder
        val nameOrder = requireNotNull(collator.get()).compare(left.trim(), right.trim())
        return if (nameOrder != 0) nameOrder else leftPackage.compareTo(rightPackage)
    }
}
