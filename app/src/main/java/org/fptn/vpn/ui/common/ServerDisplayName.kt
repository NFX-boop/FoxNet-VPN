package com.foxnet.app.ui.common

/** Presentation only. Keep the token's original server name and Auto selection untouched. */
internal data class ServerDisplayName(val text: String, val premium: Boolean) {
    companion object {
        private val suffix = Regex("""(?:\s*[-–—]\s*|\s+)premium\s*$""", RegexOption.IGNORE_CASE)

        fun from(name: String): ServerDisplayName {
            val premium = name.contains("premium", ignoreCase = true)
            val shortened = if (premium) name.replace(suffix, "").trim() else name
            return ServerDisplayName(shortened.ifBlank { name }, premium)
        }
    }
}
