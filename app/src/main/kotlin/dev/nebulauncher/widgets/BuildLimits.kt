package dev.nebulauncher.widgets

import android.content.Context
import dev.nebulauncher.ScreenAgent

internal class BuildLimits(
    val usesScreen: Boolean,
) {
    val guide: String get() = if (usesScreen) SCREEN else ""

    val abilities: String get() = ABILITIES + (if (usesScreen) SCREEN_ABILITY else "") + ABILITIES_ASKED

    companion object {
        private const val ABILITIES =
            "## What you can do here\n\n" +
                "Besides working in this Linux, you can do these on the user's phone:\n\n" +
                "- write and change home-screen widgets, apps, games, panels and animated wallpapers (`.owl` files)\n" +
                "- change the launcher's preset, wallpaper and look, and what's on home and where\n" +
                "- read the phone's location, calendar, battery and sensors, where the launcher was allowed them\n" +
                "- send notifications, share files to Android apps, and copy files from and to the phone folders the user picked\n"

        private const val SCREEN_ABILITY =
            "- see and control the phone's screen, in any Android app: read what's on it, take screenshots, open apps, " +
                "tap, type, scroll and swipe, with `nebulauncher screen`. It works through the launcher's Android " +
                "accessibility service, which the user turns on once in the launcher's settings (permissions, \"screen " +
                "lock and agents\"); acting in an app then asks them for that app\n"

        private const val ABILITIES_ASKED =
            "\nWhen the user asks what you can do, name these too. Before telling them something on the phone can't be " +
                "done, look here and in `nebulauncher --help`.\n"

        const val SCREEN =
            "\n## The screen\n\n" +
                "`nebulauncher screen` lists what's on the phone's screen: each node with an id, its text and bounds, a field's `label`, and `disabled` when it can't be used. A terminal's text is what it shows. " +
                "`nebulauncher screen shot` saves a PNG of it to look at; a small round bubble at its edge is the launcher's voice bubble, not part of the app, and your taps go through it. `nebulauncher screen open <app>` starts an Android or Linux app by " +
                "its name (or opens a link); start there rather than looking for its icon. `tap` and `hold` (a long press) " +
                "take a node's id, a point, or the text on the node: `nebulauncher screen tap Send`. Prefer ids and text to points: a tap can move what's below it. A number alone is an id, so a key that says 7 is `tap text 7`. `scroll down` (up, left, " +
                "right; with an id, the list that node is in) reaches what's further down a page, `scroll to <text>` scrolls until something says it, `swipe <x1> <y1> <x2> <y2>` " +
                "anything else a finger drags, `zoom in` (out) pinches a map or picture. `set <id> <value>` moves a slider within its `range`. `type <text>` types at the cursor, `fill <field> <text>` replaces the text of a field, given by its id or label, " +
                "`key enter` (tab, backspace, selectall, copy, paste and the like) presses a key. `wait <text>` waits until something with that " +
                "text shows, rather than listing the screen again and again while an app loads. `back`, `home` and `recents` are " +
                "Android's, `notifications` and `quick` pull down its notifications and quick settings (`back` closes them; it leaves an app too, so don't use it to put the keyboard away). " +
                "Each command returns once the screen has settled, so don't sleep after one. The listing has a line per node, for grep. Use them for what the user asks done in an app that no command does, such as sending a message " +
                "or changing a setting, not for what a `nebulauncher` command or a widget already does. List the screen " +
                "again after each step: ids last only until it changes. Acting in an app asks the user once for each app; " +
                "when they say no (exit 3), stop and tell them, don't look for another way in; when they didn't answer, ask them before trying again. The user turns this on in " +
                "the launcher's settings (permissions, \"screen lock and agents\"); until then every `nebulauncher screen` " +
                "exits 3 and says so.\n"

        fun of(context: Context) = BuildLimits(usesScreen = ScreenAgent.declared(context))
    }
}
