package com.forgebuild.everbrowse.core

/**
 * WebView checks our com.google.android.gms.version against the value IT was built with, and a
 * mismatch kills the app. Google's builds expect the standard 12451000; the AOSP build
 * (com.android.webview 124) expects 241204000. A manifest holds one value, so the detector APIs
 * stay only for Google's WebView providers and are hidden from pages everywhere else.
 */
object ShapeDetectionPolicy {
    private val GOOGLE = Regex("""com\.google\.android\.webview(\.(beta|dev|canary))?|com\.android\.chrome|com\.chrome\.(beta|dev|canary)""")

    fun isSafe(webViewPackage: String?): Boolean = webViewPackage != null && GOOGLE.matches(webViewPackage)

    const val HIDE_SCRIPT = "for (const n of ['BarcodeDetector', 'FaceDetector', 'TextDetector']) { try { delete self[n]; } catch (e) {} }"
}
