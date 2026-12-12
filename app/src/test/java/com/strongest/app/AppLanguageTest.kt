package com.strongest.app

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.strongest.app.utils.AppLanguage
import com.strongest.app.utils.AppLanguageManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** Before Android 13 the app applies the picked language itself; Android 13+ leaves it to the system. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AppLanguageTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var originalLocale: Locale

    @Before
    fun setUp() {
        originalLocale = Locale.getDefault()
        app.getSharedPreferences("app_language", Context.MODE_PRIVATE).edit().clear().commit()
        AppLanguageManager.resetForTest()
    }

    @After
    fun tearDown() {
        AppLanguageManager.resetForTest()
        Locale.setDefault(originalLocale)
    }

    @Test
    fun `following the phone leaves contexts as they are`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguageManager.current(app))
        assertSame(app, AppLanguageManager.wrap(app))
        assertSame(app.resources, AppLanguageManager.resources(app, app.resources))
    }

    @Test
    fun `picking Dutch translates activity and application strings and survives a restart`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        AppLanguageManager.set(activity, AppLanguage.DUTCH)

        assertEquals(AppLanguage.DUTCH, AppLanguageManager.current(app))
        assertEquals("Klaar om te trainen", AppLanguageManager.wrap(app).getString(R.string.ready_to_train))
        assertEquals(
            "Klaar om te trainen",
            AppLanguageManager.resources(app, app.resources).getString(R.string.ready_to_train)
        )
        assertEquals("nl", Locale.getDefault().language)

        // A fresh process reads the choice back from storage.
        AppLanguageManager.resetForTest()
        assertEquals(AppLanguage.DUTCH, AppLanguageManager.current(app))

        AppLanguageManager.set(activity, AppLanguage.SYSTEM)
        assertEquals(AppLanguage.SYSTEM, AppLanguageManager.current(app))
        assertEquals("Ready to train", AppLanguageManager.resources(app, app.resources).getString(R.string.ready_to_train))
    }
}
