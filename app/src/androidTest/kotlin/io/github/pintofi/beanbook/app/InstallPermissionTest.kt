package io.github.pintofi.beanbook.app

import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the D3 install-permission boundary on the installed APK:
 *
 * - Expert edition ships signed GitHub Releases in-app updates, so it declares
 *   `REQUEST_INSTALL_PACKAGES` in `app/src/expert/AndroidManifest.xml`.
 * - Play edition updates through Google Play and must never declare it.
 */
@RunWith(AndroidJUnit4::class)
class InstallPermissionTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun installPermissionMatchesEdition() {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS,
        )
        val declared = info.requestedPermissions?.toList().orEmpty()
        val install = "android.permission.REQUEST_INSTALL_PACKAGES"

        if (BuildConfig.FLAVOR == "expert") {
            assertTrue(
                "Expert edition requires $install for in-app updates. Declared: $declared",
                declared.contains(install),
            )
        } else {
            assertFalse(
                "Play edition must never declare $install. Declared: $declared",
                declared.contains(install),
            )
        }
    }
}
