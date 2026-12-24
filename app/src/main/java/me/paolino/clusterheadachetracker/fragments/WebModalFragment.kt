package me.paolino.clusterheadachetracker.fragments

import dev.hotwire.core.turbo.errors.VisitError
import dev.hotwire.core.turbo.webview.HotwireWebView
import dev.hotwire.navigation.destinations.HotwireDestinationDeepLink
import dev.hotwire.navigation.fragments.HotwireWebFragment

/**
 * Behaves exactly like [WebFragment], which is what the path configuration now asks for on modal screens: the modal
 * context makes a screen a modal, not its fragment. This one stays registered for installs with a cached older
 * configuration, which still ask for `hotwire://fragment/web/modal`; without it their modals wouldn't open.
 *
 * The configuration stopped asking for it because in v2.1.1 it's a bottom sheet, and the bridge components from Joe
 * Masilotti's library (form, menu, button, share) crash there: they expect a `HotwireFragment` with a toolbar. So
 * this must never become a bottom sheet again.
 */
@HotwireDestinationDeepLink(uri = "hotwire://fragment/web/modal")
class WebModalFragment : HotwireWebFragment() {
    override fun onWebViewAttached(webView: HotwireWebView) {
        super.onWebViewAttached(webView)
        attachDownloadListener(webView)
    }

    override fun onWebViewDetached(webView: HotwireWebView) {
        super.onWebViewDetached(webView)
        reportRendererGone()
    }

    override fun onVisitCompleted(location: String, completedOffline: Boolean) {
        super.onVisitCompleted(location, completedOffline)
        onVisitCompletedForAuthentication(location)
    }

    override fun onVisitErrorReceived(location: String, error: VisitError) {
        if (!handleAuthenticationError(error)) super.onVisitErrorReceived(location, error)
    }
}
