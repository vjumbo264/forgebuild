package com.forgebuild.everbrowse.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeDetectionPolicyTest {
    @Test fun keptOnlyForGoogleProviders() {
        assertTrue(ShapeDetectionPolicy.isSafe("com.google.android.webview"))
        assertTrue(ShapeDetectionPolicy.isSafe("com.google.android.webview.beta"))
        assertTrue(ShapeDetectionPolicy.isSafe("com.android.chrome"))
        assertFalse(ShapeDetectionPolicy.isSafe("com.android.webview"))
        assertFalse(ShapeDetectionPolicy.isSafe("app.vanadium.webview"))
        assertFalse(ShapeDetectionPolicy.isSafe(null))
    }
}
