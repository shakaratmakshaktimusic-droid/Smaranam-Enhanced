package com.example.assistant

/**
 * Exact-package classifier for coarse activity categories.
 *
 * Deliberately conservative: video platforms, browsers, and multi-purpose apps remain UNKNOWN
 * unless the user explicitly assigns a category. Unknown must never trigger proactive nudges.
 */
class CompanionActivityClassifier(
    initialOverrides: Map<String, CompanionActivityCategory> = DEFAULT_CATEGORIES
) {
    private val overrides = initialOverrides.toMutableMap()

    @Synchronized
    fun classify(packageName: String): CompanionActivityCategory {
        if (packageName.isBlank()) return CompanionActivityCategory.UNKNOWN
        return overrides[packageName] ?: CompanionActivityCategory.UNKNOWN
    }

    @Synchronized
    fun setUserCategory(packageName: String, category: CompanionActivityCategory?) {
        if (packageName.isBlank()) return
        if (category == null || category == CompanionActivityCategory.UNKNOWN) {
            overrides.remove(packageName)
        } else {
            overrides[packageName] = category
        }
    }

    companion object {
        private val DEFAULT_CATEGORIES = mapOf(
            "com.google.android.apps.classroom" to CompanionActivityCategory.STUDY,
            "com.duolingo" to CompanionActivityCategory.STUDY,
            "com.netflix.mediaclient" to CompanionActivityCategory.ENTERTAINMENT,
            "com.disney.disneyplus" to CompanionActivityCategory.ENTERTAINMENT,
            "com.amazon.avod.thirdpartyclient" to CompanionActivityCategory.ENTERTAINMENT,
            "com.instagram.android" to CompanionActivityCategory.SOCIAL,
            "com.zhiliaoapp.musically" to CompanionActivityCategory.SOCIAL,
            "com.facebook.katana" to CompanionActivityCategory.SOCIAL
        )
    }
}
