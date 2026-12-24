package me.paolino.clusterheadachetracker

import dev.hotwire.core.logging.HotwireLogLevel
import dev.hotwire.core.logging.HotwireLogger
import io.sentry.Breadcrumb
import io.sentry.JsonSerializer
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.android.core.ApplicationNotResponding
import io.sentry.android.core.SentryAndroidOptions
import io.sentry.protocol.Device
import io.sentry.protocol.Mechanism
import io.sentry.protocol.Message
import io.sentry.protocol.Request
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryThread
import io.sentry.protocol.User
import kotlinx.serialization.json.Json
import me.paolino.clusterheadachetracker.widget.WidgetStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.io.StringWriter
import java.util.Date
import java.util.TimeZone

class CrashReportsTest {
    private val reports = mutableListOf<SentryEvent>()

    /** The SDK builds each report as it does in the app, up to sending it. */
    @Before
    fun startSentry() {
        val options = SentryOptions()
        options.dsn = "https://key@example.com/1"
        options.addInAppInclude("me.paolino.clusterheadachetracker")
        options.beforeSend = SentryOptions.BeforeSendCallback { event, _ ->
            reports += CrashReports.scrub(event)
            null
        }
        Sentry.init(options)
    }

    @After
    fun stopSentry() = Sentry.close()

    @Test
    fun aFailedCastKeepsItsMessage() {
        Sentry.captureException(ClassCastException("WebModalFragment cannot be cast to HotwireFragment"))

        assertEquals("WebModalFragment cannot be cast to HotwireFragment", report().exceptions!!.last().value)
    }

    @Test
    fun messagesThatCanQuoteDataAreRemovedFromEveryCause() {
        val cause = NumberFormatException("For input string: \"$ATTACK_TIME\"")
        Sentry.captureException(IllegalStateException("Couldn't open $SHARED_LOG", cause))

        assertEquals(listOf(CrashReports.MESSAGE_REMOVED), report().exceptions!!.map { it.value }.distinct())
        assertEquals(listOf("NumberFormatException", "IllegalStateException"), report().exceptions!!.map { it.type })
        assertHoldsNoData(report())
    }

    @Test
    fun urlsAreRemovedFromTheMessagesThatStay() {
        Sentry.captureException(ClassCastException("$SHARED_LOG?from=$ATTACK_TIME#notes isn't a page"))

        assertEquals("(URL) isn't a page", report().exceptions!!.last().value)
        assertHoldsNoData(report())
    }

    @Test
    fun aBridgeMessageThatCantBeDecodedIsReportedWithoutItsPayload() {
        val payload = """{"ongoing":"$ATTACK_TIME","locale":"$USERNAME"}"""
        val error = runCatching { Json.decodeFromString<WidgetStatus>(payload) }.exceptionOrNull()!!
        assertTrue("The error quotes the payload", error.message!!.contains(ATTACK_TIME))

        CrashReports.BridgeErrorLogger(SilentLogger()).e("Hotwire-Core", error) { payload }

        assertEquals(CrashReports.MESSAGE_REMOVED, report().exceptions!!.last().value)
        assertHoldsNoData(report())
    }

    @Test
    fun hotwiresOtherErrorsArentReported() {
        CrashReports.BridgeErrorLogger(SilentLogger()).e("Hotwire-Core", IOException("offline")) { "" }

        assertTrue(reports.isEmpty())
    }

    @Test
    fun reportsLeaveOutThePersonThePageAndExtras() {
        val event = SentryEvent().apply {
            user = User().apply {
                id = "42"
                username = USERNAME
                ipAddress = "192.0.2.1"
            }
            request = Request().apply { url = SHARED_LOG }
            transaction = "/headache_logs/$USERNAME"
            message = Message().apply { formatted = "Attack since $ATTACK_TIME" }
            setExtra("payload", ATTACK_TIME)
            threads = listOf(SentryThread().apply { name = "OkHttp $SHARED_LOG" })
        }

        val scrubbed = CrashReports.scrub(event)

        assertNull(scrubbed.user)
        assertNull(scrubbed.request)
        assertNull(scrubbed.message)
        assertEquals("OkHttp (URL)", scrubbed.threads!!.single().name)
        assertHoldsNoData(scrubbed)
    }

    @Test
    fun reportsLeaveOutWhatIdentifiesTheDevice() {
        val event = SentryEvent()
        event.contexts.setDevice(
            Device().apply {
                id = "installation-id"
                bootTime = Date()
                timezone = TimeZone.getTimeZone("Europe/Berlin")
                locale = "de_DE"
                model = "Pixel 9"
            },
        )

        val device = CrashReports.scrub(event).contexts.device!!

        assertNull(device.id)
        assertNull(device.bootTime)
        assertNull(device.timezone)
        assertNull(device.locale)
        assertEquals("Pixel 9", device.model)
    }

    @Test
    fun aLostRendererIsReportedOnce() {
        CrashReports.rendererGone()
        CrashReports.rendererGone()

        assertEquals(CrashReports.RENDERER_GONE, report().message!!.formatted)
    }

    @Test
    fun freezesAndNativeCrashesKeepTheirNames() {
        val freeze = SentryException().apply {
            module = ApplicationNotResponding::class.java.`package`!!.name
            type = ApplicationNotResponding::class.java.simpleName
            value = "ANR for at least 5000 ms."
        }
        val nativeCrash = SentryException().apply {
            type = "SIGSEGV"
            value = "Segfault"
            mechanism = Mechanism().apply { type = "signalhandler" }
        }

        val scrubbed = CrashReports.scrub(SentryEvent().apply { exceptions = listOf(freeze, nativeCrash) })

        assertEquals(listOf("ANR for at least 5000 ms.", "Segfault"), scrubbed.exceptions!!.map { it.value })
    }

    @Test
    fun crashesAreGroupedByWhereTheyHappened() {
        Sentry.captureException(IllegalStateException("one"))

        assertEquals(
            listOf("{{ default }}", "${CrashReportsTest::class.java.name}.crashesAreGroupedByWhereTheyHappened"),
            report().fingerprints,
        )
    }

    @Test
    fun onlyTheSdksLifecycleBreadcrumbsStay() {
        val screen = Breadcrumb().apply { category = "ui.lifecycle" }

        assertEquals(screen, CrashReports.keep(screen))
        assertNull(CrashReports.keep(Breadcrumb.http(SHARED_LOG, "GET")))
        assertNull(CrashReports.keep(Breadcrumb.userInteraction("click", "new_log", null)))
        assertNull(CrashReports.keep(Breadcrumb(ATTACK_TIME)))
    }

    @Test
    @Suppress("DEPRECATION")
    fun onlyCrashesAnrsAndNativeCrashesAreCaptured() {
        val options = SentryAndroidOptions().also(CrashReports::configure)

        assertTrue(options.isEnableUncaughtExceptionHandler)
        assertTrue(options.isAnrEnabled)
        assertTrue(options.isEnableNdk)
        assertNotNull(options.beforeSend)
        assertNotNull(options.beforeBreadcrumb)

        assertFalse(options.isSendDefaultPii)
        assertFalse(options.dataCollectionResolver.isUserInfo)
        assertFalse(options.isAttachScreenshot)
        assertFalse(options.isAttachViewHierarchy)
        assertFalse(options.isAttachAnrThreadDump)
        assertFalse(options.isTombstoneEnabled)
        assertFalse(options.isTracingEnabled)
        assertFalse(options.isProfilingEnabled)
        assertFalse(options.isContinuousProfilingEnabled)
        assertFalse(options.sessionReplay.isSessionReplayEnabled)
        assertFalse(options.logs.isEnabled)
        assertFalse(options.isEnableAutoSessionTracking)
        assertFalse(options.isEnableUserInteractionBreadcrumbs)
        assertFalse(options.isEnableUserInteractionTracing)
        assertFalse(options.isEnableSystemEventBreadcrumbs)
        assertFalse(options.isEnableNetworkEventBreadcrumbs)
    }

    @Test
    fun reportsNameTheRelease() {
        val options = SentryAndroidOptions().also(CrashReports::configure)

        assertEquals(
            "cluster-headache-tracker-android@${BuildConfig.VERSION_NAME}+${BuildConfig.VERSION_CODE}",
            options.release,
        )
        assertEquals(if (BuildConfig.DEBUG) "development" else "production", options.environment)
    }

    private fun report() = reports.single()

    /** Looks through the whole report as it would be sent, so a field the scrubber forgets shows up. */
    private fun assertHoldsNoData(event: SentryEvent) {
        val json = StringWriter().also { JsonSerializer(SentryOptions()).serialize(event, it) }.toString()
        listOf(ATTACK_TIME, USERNAME, "shared_logs").forEach { assertFalse("$it in $json", json.contains(it)) }
    }

    private class SilentLogger : HotwireLogger {
        override var logLevel = HotwireLogLevel.NONE
        override fun v(tag: String, msg: () -> String) = Unit
        override fun d(tag: String, msg: () -> String) = Unit
        override fun i(tag: String, msg: () -> String) = Unit
        override fun w(tag: String, msg: () -> String) = Unit
        override fun e(tag: String, throwable: Throwable?, msg: () -> String) = Unit
    }

    private companion object {
        const val ATTACK_TIME = "2026-12-24T03:12:00Z"
        const val USERNAME = "night-owl"
        const val SHARED_LOG = "https://clusterheadachetracker.com/shared_logs/aB3dE5fG7hJ9"
    }
}
