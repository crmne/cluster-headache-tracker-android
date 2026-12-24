package me.paolino.clusterheadachetracker

import android.content.Context
import dev.hotwire.core.config.Hotwire
import dev.hotwire.core.logging.HotwireLogger
import io.sentry.Breadcrumb
import io.sentry.KeyValueCollectionBehavior
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.android.core.SentryAndroid
import io.sentry.android.core.SentryAndroidOptions
import io.sentry.protocol.SentryException
import kotlinx.serialization.SerializationException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reports crashes, ANRs and native crashes to our own Bugsink (errors.plenty.is), which takes the Sentry SDK's events.
 *
 * What people log, read and open here is health data, so a report says where the code failed and on what device, never
 * what was on screen or who was using it. Whatever else the SDK could collect is off ([configure]), and what's left
 * passes only if it's known to hold no data ([keep], [scrub]). The privacy policy says so; change it with them.
 */
object CrashReports {
    const val RENDERER_GONE = "The web view's renderer process is gone"
    const val MESSAGE_REMOVED = "(message removed)"

    /** What the SDK's own lifecycle breadcrumbs are called: the activity, the app, low memory and rotation. */
    private val safeBreadcrumbs = setOf("ui.lifecycle", "app.lifecycle", "device.event", "device.orientation")

    /**
     * Exceptions whose message only ever describes code, such as the two classes of a failed cast. Any other message
     * can quote what the code was working on (a parser its input, an intent its URL), so it's removed.
     */
    private val typesWithSafeMessages = setOf(
        "android.view.InflateException",
        "io.sentry.android.core.ApplicationNotResponding",
        "java.lang.ClassCastException",
        "java.lang.ClassNotFoundException",
        "java.lang.NoClassDefFoundError",
        "java.lang.NoSuchMethodError",
        "java.lang.NullPointerException",
        "java.lang.OutOfMemoryError",
        "java.lang.StackOverflowError",
        "java.lang.UnsatisfiedLinkError",
        "kotlin.UninitializedPropertyAccessException",
    )

    /** What sentry-native calls a crash it caught; its message is the signal's name. */
    private const val NATIVE_CRASH = "signalhandler"

    private val url = Regex("""[a-zA-Z][a-zA-Z0-9+.-]*://\S+""")
    private val rendererGoneReported = AtomicBoolean()

    /** Debug builds have no DSN, so they report nothing unless one is built in with `-PsentryDsn`. */
    fun start(context: Context) {
        if (BuildConfig.SENTRY_DSN.isEmpty()) return

        SentryAndroid.init(context) { configure(it) }
        Hotwire.config.logger = BridgeErrorLogger(Hotwire.config.logger)
    }

    /** The tabs' web views share one renderer, so they all lose it at once: one report says it. */
    fun rendererGone() {
        if (rendererGoneReported.compareAndSet(false, true)) Sentry.captureMessage(RENDERER_GONE, SentryLevel.ERROR)
    }

    internal fun configure(options: SentryAndroidOptions) {
        options.dsn = BuildConfig.SENTRY_DSN
        options.release = "cluster-headache-tracker-android@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}"
        options.environment = if (BuildConfig.DEBUG) "development" else "production"

        // Takes over from sendDefaultPii (off by default), which the SDK is dropping. Once one of these is set, the
        // ones left out are on.
        options.dataCollection.apply {
            userInfo = false
            cookies = KeyValueCollectionBehavior.off()
            urlQueryParams = KeyValueCollectionBehavior.off()
            httpHeaders.request = KeyValueCollectionBehavior.off()
            httpHeaders.response = KeyValueCollectionBehavior.off()
            httpBodies = emptySet()
        }

        // Send nothing until something goes wrong: these would say each time the app is opened.
        options.isEnableAutoSessionTracking = false
        options.isSendClientReports = false

        // Battery, network and storage, and a check for root that some stores take for malware.
        options.isCollectAdditionalContext = false
        options.isEnableRootCheck = false

        options.isEnableUserInteractionBreadcrumbs = false
        options.isEnableSystemEventBreadcrumbs = false
        options.isEnableNetworkEventBreadcrumbs = false
        options.isEnableAnrWarningBreadcrumbs = false

        options.beforeBreadcrumb = SentryOptions.BeforeBreadcrumbCallback { breadcrumb, _ -> keep(breadcrumb) }
        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ -> scrub(event) }
    }

    internal fun keep(breadcrumb: Breadcrumb): Breadcrumb? = breadcrumb.takeIf { it.category in safeBreadcrumbs }

    internal fun scrub(event: SentryEvent): SentryEvent {
        event.user = null
        event.request = null
        event.transaction = null
        event.extras = null
        event.message = event.message?.takeIf { it.formatted == RENDERER_GONE }

        // The SDK's ID for this installation, and what could tell one device from another.
        event.contexts.device?.apply {
            id = null
            bootTime = null
            timezone = null
            locale = null
        }

        event.exceptions?.forEach { it.value = safeMessage(it) }
        event.threads?.forEach { thread -> thread.name = thread.name?.let(::withoutUrls) }

        // Bugsink groups by type and message, which would make one issue of all crashes whose message is removed.
        if (event.fingerprints.isNullOrEmpty()) {
            event.fingerprints = crashSite(event)?.let { listOf("{{ default }}", it) }
        }
        return event
    }

    private fun safeMessage(exception: SentryException): String? {
        val message = exception.value ?: return null
        val safe = "${exception.module}.${exception.type}" in typesWithSafeMessages ||
            exception.mechanism?.type == NATIVE_CRASH
        return if (safe) withoutUrls(message) else MESSAGE_REMOVED
    }

    /** Not only the query and fragment: paths hold log numbers and the tokens of shared logs. */
    private fun withoutUrls(text: String) = url.replace(text, "(URL)")

    /** The method that crashed: the last of ours on the stack, or the last one if none is. */
    private fun crashSite(event: SentryEvent): String? {
        val frames = event.exceptions?.lastOrNull()?.stacktrace?.frames.orEmpty()
        val frame = frames.lastOrNull { it.isInApp == true } ?: frames.lastOrNull()
        return frame?.module?.let { "$it.${frame.function}" }
    }

    /**
     * A bridge message Hotwire can't decode never reaches its component, and only the log says so. The report names
     * the component by its place on the stack; the error quotes the message, which [scrub] removes. Components that
     * throw need nothing here: that's a crash.
     */
    internal class BridgeErrorLogger(private val logger: HotwireLogger) : HotwireLogger by logger {
        override fun e(tag: String, throwable: Throwable?, msg: () -> String) {
            if (throwable is SerializationException) Sentry.captureException(throwable)
            logger.e(tag, throwable, msg)
        }
    }
}
