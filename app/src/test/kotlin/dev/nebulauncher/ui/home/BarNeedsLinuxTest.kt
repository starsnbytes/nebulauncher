package dev.nebulauncher.ui.home

import dev.nebulauncher.widgets.BarFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarNeedsLinuxTest {
    @Test fun aBarNeedingLinuxIsReportedOnlyWhenLinuxIsNotInstalled() {
        assertTrue(BarFile.NeedsLinux.reportedWith(LinuxPhase.Absent))
        for (phase in listOf(LinuxPhase.Checking, LinuxPhase.Installing, LinuxPhase.Installed, LinuxPhase.Stopped)) {
            assertFalse(phase.name, BarFile.NeedsLinux.reportedWith(phase))
        }
    }

    @Test fun otherBarProblemsAreReportedWhileLinuxStarts() {
        assertTrue(BarFile.Broken.reportedWith(LinuxPhase.Checking))
    }
}
