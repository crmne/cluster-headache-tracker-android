package me.paolino.clusterheadachetracker

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.appbar.MaterialToolbar
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolbarTest {
    @Test
    fun navigationIconShowsInLightAndDarkAndHasAName() {
        for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val context = themedContext(night)

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val toolbar = MaterialToolbar(context)
                assertEquals(context.getColor(R.color.brand_on_surface), toolbar.navigationIconTint)
                assertEquals(context.getString(R.string.navigate_back), toolbar.navigationContentDescription)
            }
        }
    }

    private fun themedContext(night: Int): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(app.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        }
        return ContextThemeWrapper(app.createConfigurationContext(configuration), R.style.Theme_ClusterHeadacheTracker)
    }
}
