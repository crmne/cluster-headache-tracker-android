package me.paolino.clusterheadachetracker

import android.app.Application
import android.content.Context
import android.webkit.CookieManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.material.color.DynamicColors
import com.masilotti.bridgecomponents.shared.Bridgework
import dev.hotwire.core.bridge.KotlinXJsonConverter
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.logging.HotwireLogLevel
import dev.hotwire.core.turbo.config.PathConfiguration
import dev.hotwire.core.turbo.webview.HotwireWebView
import dev.hotwire.navigation.config.defaultFragmentDestination
import dev.hotwire.navigation.config.registerBridgeComponents
import dev.hotwire.navigation.config.registerFragmentDestinations
import dev.hotwire.navigation.config.registerRouteDecisionHandlers
import dev.hotwire.navigation.routing.AppNavigationRouteDecisionHandler
import dev.hotwire.navigation.routing.BrowserTabRouteDecisionHandler
import dev.hotwire.navigation.routing.SystemNavigationRouteDecisionHandler
import me.paolino.clusterheadachetracker.bridge.AppButtonComponent
import me.paolino.clusterheadachetracker.bridge.DownloadComponent
import me.paolino.clusterheadachetracker.bridge.WidgetStatusComponent
import me.paolino.clusterheadachetracker.downloads.DownloadRouteDecisionHandler
import me.paolino.clusterheadachetracker.fragments.WebFragment
import me.paolino.clusterheadachetracker.fragments.WebModalFragment

class ClusterHeadacheTrackerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReports.start(this)

        // Start out explicitly following the system so the theme bridge component's `{theme: null}` is a no-op
        // instead of a night-mode change that recreates the activity.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        DynamicColors.applyToActivitiesIfAvailable(this)
        CookieManager.getInstance().setAcceptCookie(true)
        configureHotwire()
    }

    private fun configureHotwire() {
        Hotwire.config.logger.logLevel = if (BuildConfig.DEBUG) HotwireLogLevel.DEBUG else HotwireLogLevel.NONE
        Hotwire.config.webViewDebuggingEnabled = BuildConfig.DEBUG
        Hotwire.config.jsonConverter = KotlinXJsonConverter()
        Hotwire.config.applicationUserAgentPrefix = AppUserAgent.prefix(this)
        Hotwire.config.makeCustomWebView = ::makeWebView

        Hotwire.loadPathConfiguration(
            context = this,
            location = PathConfiguration.Location(
                assetFilePath = "json/path-configuration.json",
                remoteFileUrl = "${AppConfig.BASE_URL}/configurations/android_v2.json",
            ),
        )

        Hotwire.defaultFragmentDestination = WebFragment::class
        Hotwire.registerFragmentDestinations(
            WebFragment::class,
            WebModalFragment::class,
        )
        Hotwire.registerRouteDecisionHandlers(
            DownloadRouteDecisionHandler(),
            AppNavigationRouteDecisionHandler(),
            BrowserTabRouteDecisionHandler(),
            SystemNavigationRouteDecisionHandler(),
        )
        @Suppress("SpreadOperator")
        Hotwire.registerBridgeComponents(*bridgeComponents.toTypedArray())
    }

    /**
     * No white flash before a page paints in dark mode: the web view starts on the page's own background. No scroll
     * bars either, which native screens don't show.
     */
    private fun makeWebView(context: Context): HotwireWebView = HotwireWebView(context).apply {
        setBackgroundColor(ContextCompat.getColor(context, R.color.page_background))
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
    }

    companion object {
        /**
         * Joe Masilotti's core components (alert, form, haptic, menu, review-prompt, search, share, theme, toast),
         * our own `button` (native print and sign-out), `download` for PDF reports, and `widget-status` for the
         * home-screen widget and shortcuts.
         */
        val bridgeComponents = Bridgework.coreComponents
            .filter { it.name != "button" }
            .plus(AppButtonComponent.factory)
            .plus(DownloadComponent.factory)
            .plus(WidgetStatusComponent.factory)
    }
}
