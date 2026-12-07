package com.example.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class CompanionActivityClassifierTest {
    @Test
    fun knownSinglePurposeAppsUseConservativeDefaults() {
        val classifier = CompanionActivityClassifier()
        assertEquals(
            CompanionActivityCategory.STUDY,
            classifier.classify("com.google.android.apps.classroom")
        )
        assertEquals(
            CompanionActivityCategory.ENTERTAINMENT,
            classifier.classify("com.netflix.mediaclient")
        )
    }

    @Test
    fun ambiguousAppsRemainUnknown() {
        val classifier = CompanionActivityClassifier()
        assertEquals(CompanionActivityCategory.UNKNOWN, classifier.classify("com.google.android.youtube"))
        assertEquals(CompanionActivityCategory.UNKNOWN, classifier.classify("com.android.chrome"))
        assertEquals(CompanionActivityCategory.UNKNOWN, classifier.classify("unknown.package"))
    }

    @Test
    fun userOverrideCanClassifyDevotionalAppAndCanBeCleared() {
        val classifier = CompanionActivityClassifier()
        classifier.setUserCategory("org.example.devotional", CompanionActivityCategory.DEVOTIONAL)
        assertEquals(
            CompanionActivityCategory.DEVOTIONAL,
            classifier.classify("org.example.devotional")
        )

        classifier.setUserCategory("org.example.devotional", null)
        assertEquals(
            CompanionActivityCategory.UNKNOWN,
            classifier.classify("org.example.devotional")
        )
    }
}
