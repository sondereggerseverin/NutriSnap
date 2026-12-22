package ch.nutrisnap.app.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateTest {
    @Test
    fun `reads the build number from the release title`() {
        assertEquals(1350, AppUpdate.parseBuildNumber("Debug Build #1350"))
        assertNull(AppUpdate.parseBuildNumber("Debug Build"))
        assertNull(AppUpdate.parseBuildNumber(""))
    }
}
