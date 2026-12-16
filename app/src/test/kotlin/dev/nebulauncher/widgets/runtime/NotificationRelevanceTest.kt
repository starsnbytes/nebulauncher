package dev.nebulauncher.widgets.runtime

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRelevanceTest {
    @Test fun aTitledPlainNotificationMatters() {
        assertTrue(Notifications.matters(0, true, "a", emptySet()))
    }

    @Test fun ongoingForegroundAndSummariesDoNot() {
        for (flag in listOf(Notification.FLAG_ONGOING_EVENT, Notification.FLAG_FOREGROUND_SERVICE, Notification.FLAG_GROUP_SUMMARY)) {
            assertFalse(Notifications.matters(flag, true, "a", emptySet()))
        }
    }

    @Test fun anUntitledOneDoesNot() {
        assertFalse(Notifications.matters(0, false, "a", emptySet()))
    }

    @Test fun oneThatWasShownMattersWhenItTurnsHidden() {
        assertTrue(Notifications.matters(Notification.FLAG_ONGOING_EVENT, true, "a", setOf("a")))
    }
}
