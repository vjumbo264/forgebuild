package com.forgebuild.everbrowse

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The merged, installed manifest must carry the value WebView's Play services client expects. */
@RunWith(AndroidJUnit4::class)
class GmsMetaDataTest {
    @Test fun installedManifestCarriesPlayServicesVersion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertEquals(12451000, info.metaData?.getInt("com.google.android.gms.version"))
    }
}
