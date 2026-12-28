package com.forgebuild.everbrowse.core

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards crash_fix_1: WebView's shape detection needs the Play services tag in our manifest. */
class GmsManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test fun manifestDeclaresPlayServicesVersion() {
        val application = manifest.substringAfter("<application").substringBefore("</application>")
        assertTrue(Regex("""<meta-data\s+android:name="com\.google\.android\.gms\.version"\s+android:value="@integer/google_play_services_version"\s*/>""")
            .containsMatchIn(application))
    }

    @Test fun playServicesBaseIsADependency() {
        assertTrue(File("build.gradle.kts").readText().contains("\"com.google.android.gms:play-services-base:"))
    }
}
