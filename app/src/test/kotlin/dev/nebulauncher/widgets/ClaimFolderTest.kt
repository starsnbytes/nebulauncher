package dev.nebulauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class ClaimFolderTest {
    @Test fun splittingAFolderGivesEachTileItsOwnKey() {
        val claimed = HashSet<String>()
        val social = HomeStore.claimFolder("folder:x", claimed) { "folder:new-social" }
        val work = HomeStore.claimFolder("folder:x", claimed) { "folder:new-work" }
        assertEquals("folder:x", social)
        assertEquals("folder:new-work", work)
    }

    @Test fun aTileWhoseAppsWereLooseGetsAFreshKey() {
        assertEquals("folder:fresh", HomeStore.claimFolder(null, HashSet()) { "folder:fresh" })
    }
}
