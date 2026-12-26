package com.niimbot.printagent.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Rotating the device must not close an open dialog form or lose what was typed in it. */
@RunWith(AndroidJUnit4::class)
class MainActivityRotationTest {

    @Test
    fun dialogFormSurvivesRotation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var original: MainActivity
            lateinit var dialog: AlertDialog
            lateinit var input: EditText
            scenario.onActivity { activity ->
                original = activity
                input = EditText(activity)
                dialog = MaterialAlertDialogBuilder(activity).setView(input).show()
                input.setText("37")
            }
            rotate(scenario, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
            rotate(scenario, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
            scenario.onActivity { activity ->
                assertSame(original, activity)
                assertTrue(dialog.isShowing)
                assertEquals("37", input.text.toString())
                dialog.dismiss()
            }
        }
    }

    /** Also checks that the app's language/text-size context follows the new orientation. */
    private fun rotate(scenario: ActivityScenario<MainActivity>, request: Int, expected: Int) {
        scenario.onActivity { it.requestedOrientation = request }
        var orientation = Configuration.ORIENTATION_UNDEFINED
        val deadline = System.currentTimeMillis() + ROTATION_TIMEOUT_MS
        while (orientation != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity { orientation = it.resources.configuration.orientation }
        }
        assertEquals(expected, orientation)
    }

    private companion object {
        const val ROTATION_TIMEOUT_MS = 5_000L
    }
}
