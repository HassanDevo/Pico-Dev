package ai.picodev.crash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundServiceCrashTest {
    private val message = "Context.startForegroundService() did not then call Service.startForeground()"

    @Test fun componentComesBeforeLongExceptionName() {
        val error = "android.app.RemoteServiceException\$${ForegroundServiceCrash.EXCEPTION}: $message: " +
            "ServiceRecord{3dee7a u0 ai.picodev/ai.picodev.app.TermuxService c:ai.picodev}"
        assertEquals("TermuxService\n${ForegroundServiceCrash.EXCEPTION}", ForegroundServiceCrash.summary(error))
    }

    @Test fun oldScreenReportsStillShowTheService() {
        val error = "android.app.RemoteServiceException\$<hidden>: $message: " +
            "ServiceRecord{3dee7a u10 ai.picodev/androidx.work.impl.foreground.SystemForegroundService}"
        assertEquals("SystemForegroundService\n${ForegroundServiceCrash.EXCEPTION}", ForegroundServiceCrash.summary(error))
    }

    @Test fun reportsWithoutComponentsAndUnrelatedErrorsArePreserved() {
        assertEquals(message, ForegroundServiceCrash.summary(message))
        assertNull(ForegroundServiceCrash.summary("java.lang.IllegalStateException: service is unavailable"))
    }

    @Test fun scrubberKeepsTheExceptionNameAndStillRemovesOtherLongValues() {
        val error = "android.app.RemoteServiceException\$${ForegroundServiceCrash.EXCEPTION}: $message: " +
            "ServiceRecord{3dee7a u0 ai.picodev/.app.TermuxService}"
        val report = "$error\nExtra: ${"a".repeat(40)}"
        assertEquals("$error\nExtra: <hidden>", CrashReportScrubber.scrub("ai.picodev", report))
    }
}
