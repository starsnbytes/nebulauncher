package dev.nebulauncher.upgrade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

class ManagedFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val base get() = tmp.root
    private val files get() = ManagedFiles(base, File(base, "managed.json"))

    private fun seeded(
        name: String,
        text: String,
    ) = Managed.text(File(base, name), Policy.Seeded) { text }

    private fun owned(
        name: String,
        text: String,
    ) = Managed.text(File(base, name), Policy.Owned) { text }

    private fun read(name: String) = File(base, name).readText()

    @Test fun writesNewFiles() {
        files.sync(listOf(seeded("a.conf", "v1"), owned("bin/shim", "#!/bin/sh")))
        assertEquals("v1", read("a.conf"))
        assertEquals("#!/bin/sh", read("bin/shim"))
    }

    @Test fun updatesUneditedDefaults() {
        files.sync(listOf(seeded("a.conf", "v1")))
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("v2", read("a.conf"))
    }

    @Test fun aDefaultWrittenBackAndRecordedGetsUpdatesAgain() {
        files.sync(listOf(seeded("a.conf", "v1")))
        File(base, "a.conf").writeText("a theme's")
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("a theme's", read("a.conf"))
        File(base, "a.conf").writeText("v2")
        files.record(File(base, "a.conf"), "v2".toByteArray())
        files.sync(listOf(seeded("a.conf", "v3")))
        assertEquals("v3", read("a.conf"))
    }

    @Test fun keepsEditedDefaults() {
        files.sync(listOf(seeded("a.conf", "v1")))
        File(base, "a.conf").writeText("mine")
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("mine", read("a.conf"))
        files.sync(listOf(seeded("a.conf", "v3")))
        assertEquals("mine", read("a.conf"))
    }

    @Test fun neverAdoptsFilesThatWereThereFirst() {
        File(base, "a.conf").writeText("theirs")
        files.sync(listOf(seeded("a.conf", "v1")))
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("theirs", read("a.conf"))
    }

    @Test fun doesNotBringBackDeletedDefaults() {
        files.sync(listOf(seeded("a.conf", "v1")))
        File(base, "a.conf").delete()
        files.sync(listOf(seeded("a.conf", "v2")))
        assertFalse(File(base, "a.conf").exists())
    }

    @Test fun alwaysRewritesOwnedFiles() {
        files.sync(listOf(owned("shim", "v1")))
        File(base, "shim").writeText("broken")
        files.sync(listOf(owned("shim", "v2")))
        assertEquals("v2", read("shim"))
    }

    @Test fun removesDroppedFilesUnlessEdited() {
        files.sync(listOf(seeded("old.desktop", "x"), seeded("edited.desktop", "y"), seeded("kept.desktop", "z")))
        File(base, "edited.desktop").writeText("mine")
        files.sync(listOf(seeded("kept.desktop", "z")))
        assertFalse(File(base, "old.desktop").exists())
        assertEquals("mine", read("edited.desktop"))
        assertEquals("z", read("kept.desktop"))
    }

    @Test fun forgetAllStartsOver() {
        files.sync(listOf(seeded("a.conf", "v1")))
        files.forgetAll()
        File(base, "a.conf").delete()
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("v2", read("a.conf"))
    }

    @Test fun executableFlag() {
        files.sync(listOf(Managed.text(File(base, "run"), Policy.Owned, executable = true) { "#!/bin/sh" }, owned("plain", "x")))
        assertTrue(File(base, "run").canExecute())
        assertFalse(File(base, "plain").canExecute())
    }

    @Test fun aLinkPlantedAtTheTempNameIsNotWrittenThrough() {
        val own = tmp.newFolder("private").let { File(it, "steps.json").apply { writeText("mine") } }
        val dir = tmp.newFolder("guest")
        Files.createSymbolicLink(File(dir, ".x.done.tmp").toPath(), own.toPath())
        writeAtomically(File(dir, "x.done"), "ok\n".toByteArray())
        assertEquals("mine", own.readText())
        assertTrue(Files.isRegularFile(File(dir, "x.done").toPath(), LinkOption.NOFOLLOW_LINKS))
        assertEquals("ok\n", File(dir, "x.done").readText())
        assertEquals(listOf("x.done"), dir.list()!!.toList())
    }

    @Test fun aLinkedFolderInLinuxIsNotWrittenInto() {
        val prefs = File(tmp.newFolder("private"), "shared_prefs").apply { mkdir() }
        File(base, "arch/usr/local").mkdirs()
        Files.createSymbolicLink(File(base, "arch/usr/local/bin").toPath(), prefs.toPath())
        files.sync(listOf(owned("arch/usr/local/bin/xdg-open", "#!/bin/sh"), seeded("arch/root/.bashrc", "v1")))
        assertEquals(0, prefs.list()!!.size)
        assertEquals("the others still sync", "v1", read("arch/root/.bashrc"))
    }

    @Test fun aLinkAtASeededFileIsTheUsersAndNotReadThrough() {
        files.sync(listOf(seeded("a.conf", "v1")))
        val own = File(tmp.newFolder("private"), "launcher.xml").apply { writeText("v1") }
        File(base, "a.conf").delete()
        Files.createSymbolicLink(File(base, "a.conf").toPath(), own.toPath())
        files.sync(listOf(seeded("a.conf", "v2")))
        files.sync(emptyList())
        assertTrue(Files.isSymbolicLink(File(base, "a.conf").toPath()))
        assertEquals("v1", own.readText())
    }

    @Test fun aLinkAtAnOwnedFileIsReplaced() {
        val own = File(tmp.newFolder("private"), "launcher.xml").apply { writeText("mine") }
        Files.createSymbolicLink(File(base, "shim").toPath(), own.toPath())
        files.sync(listOf(owned("shim", "v1")))
        assertTrue(Files.isRegularFile(File(base, "shim").toPath(), LinkOption.NOFOLLOW_LINKS))
        assertEquals("v1", read("shim"))
        assertEquals("mine", own.readText())
    }

    @Test(timeout = 10_000) fun aPipeAtASeededFileIsLeftWithoutWaitingOnIt() {
        assertEquals(0, ProcessBuilder("mkfifo", File(base, "a.conf").path).start().waitFor())
        files.sync(listOf(seeded("a.conf", "v1")))
        assertFalse(Files.isRegularFile(File(base, "a.conf").toPath(), LinkOption.NOFOLLOW_LINKS))
    }

    @Test fun aFailedWriteRemovesNothingAndRetries() {
        files.sync(listOf(seeded("a.conf", "v1"), seeded("b.conf", "x")))
        val broken = Managed(File(base, "a.conf"), Policy.Seeded) { error("asset missing") }
        files.sync(listOf(broken))
        assertEquals("x", read("b.conf"))
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("v2", read("a.conf"))
        assertFalse(File(base, "b.conf").exists())
    }

    @Test fun readsNothingThroughALinkOrALinkedFolder() {
        val private = tmp.newFolder("private").apply { File(this, "launcher.xml").writeText("mine") }
        val guest = tmp.newFolder("guest").apply { File(this, "a.owl").writeText("ok") }
        Files.createSymbolicLink(File(guest, "b.owl").toPath(), File(private, "launcher.xml").toPath())
        Files.createSymbolicLink(File(guest, ".errors").toPath(), private.toPath())
        assertEquals("ok", String(readWithoutFollowing(File(guest, "a.owl"), 2)!!))
        assertNull(readWithoutFollowing(File(guest, "b.owl"), 100))
        assertNull(readWithoutFollowing(File(guest, ".errors/launcher.xml"), 100))
        assertNull(readWithoutFollowing(File(guest, "gone.owl"), 100))
        assertThrows(IOException::class.java) { readWithoutFollowing(File(guest, "a.owl"), 1) }
    }

    @Test fun aLinkedFolderOnTheWayIsSeen() {
        val private = tmp.newFolder("private")
        File(base, "arch/root").mkdirs()
        Files.createSymbolicLink(File(base, "arch/root/.config").toPath(), private.toPath())
        assertTrue(File(base, "arch/root/.bashrc").reachedWithoutLinks(base))
        assertFalse(File(base, "arch/root/.config/nebulauncher/style/style.toml").reachedWithoutLinks(base))
        assertFalse(File(private, "launcher.xml").reachedWithoutLinks(File(base, "arch")))
    }

    @Test fun neverWritesIntoALinkedFolder() {
        val private = tmp.newFolder("private")
        val guest = tmp.newFolder("guest")
        Files.createSymbolicLink(File(guest, "widgets").toPath(), private.toPath())
        assertThrows(IllegalStateException::class.java) { writeAtomically(File(guest, "widgets/a.owl"), "x".toByteArray()) }
        assertEquals(0, private.list()!!.size)
    }

    @Test fun aLinkedFolderIsSwappedForARealOne() {
        val private = tmp.newFolder("private").apply { File(this, "launcher.xml").writeText("mine") }
        val link = File(tmp.newFolder("guest"), ".errors")
        Files.createSymbolicLink(link.toPath(), private.toPath())
        val folder = folderWithoutLink(link)
        assertTrue(Files.isDirectory(folder.toPath(), LinkOption.NOFOLLOW_LINKS))
        assertEquals(0, folder.list()!!.size)
        assertEquals("mine", File(private, "launcher.xml").readText())
    }

    @Test fun copiesLeaveLinksBehind() {
        val private = tmp.newFolder("private").apply { File(this, "launcher.xml").writeText("mine") }
        val from = tmp.newFolder("from").apply { File(this, "style/style.toml").apply { parentFile!!.mkdirs() }.writeText("a") }
        Files.createSymbolicLink(File(from, "style/colors.toml").toPath(), File(private, "launcher.xml").toPath())
        Files.createSymbolicLink(File(from, "widgets").toPath(), private.toPath())
        val to = File(base, "to")
        copyWithoutLinks(from, to)
        assertEquals("a", File(to, "style/style.toml").readText())
        assertEquals(listOf("style"), to.list()!!.toList())
        assertEquals(listOf("style.toml"), File(to, "style").list()!!.toList())
    }
}
