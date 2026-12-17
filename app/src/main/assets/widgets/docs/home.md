# Home and scripts

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

## Home's layout

`~/.config/nebulauncher/home/layout.toml` is home as it is: its pages left to
right, and where each tile sits. Moving things on the phone rewrites it, and
home follows your edits within a second. A widget's `page:`, `order:` and
`size:` only place it the first time; after that, move it here.

```toml
version = 1
columns = 6   # the grid the cells are on; home.columns in ../style/style.toml sets the grid

[[page]]                  # left of page 1: a face fills its page
face = "terminal.owl"

[[page]]                  # page 1, where home opens by default: the first page of tiles
tiles = [
  { widget = "50-memory.owl", x = 0, y = 0, w = 3, h = 4 },
  { app = "org.mozilla.firefox", x = 3, y = 0 },
  { folder = "Work", x = 4, y = 0, apps = ["com.slack", "linux:foot"] },
  { widget = "20-fetch.owl" },   # no x and y: the first free spot, at its size:
]
```

- Pages are `[[page]]` blocks in order: move a block to move the page. The
  first one with tiles is page 1; faces before it are left of it.
  Home opens on page 1 and returns to it when Home is pressed with nothing
  open; `home.home-page` in ../style/style.toml picks another (0 is the face
  left of page 1).
- `x` and `y` count cells from the top left; `w` and `h` are a widget's size.
  Apps and folders are one cell. A tile off the grid or on top of one before it
  takes the first free spot instead. How many rows fit depends on the phone: `owl-check <a widget on home>`
  says the grid, as `on a grid of 6x11` (columns x rows).
- `app` is an Android package (`"org.mozilla.firefox"`), an activity with its
  profile when there's more than one (`"com.android.chrome/.Main@10"`),
  `"linux:<desktop id>"`, `"owl:<file>"` for an owl app, or `"shortcut:<id>"` for an app's shortcut pinned
  from its long-press menu (leave those as they are: only the launcher knows the id). Adding one pins it;
  removing it takes it off home (it stays installed).
- A widget file left out of the file stays where it is, and a new file goes by
  its `page:`, `order:` and `size:`. To take a widget off home, move its file to
  `.removed/`.
- What couldn't be read is in `errors.txt` next to it, and on the phone's home.
  A file that doesn't parse changes nothing, and isn't saved over until it's fixed.

An installed app's own Android widget is another kind of tile:
`{ androidWidget = "nw-…", provider = "package/.Widget" }`. The `androidWidget`
value is the launcher's slot name, not an Android widget id, and `provider` is
the app's app-widget provider. The user adds one from home's long-press menu
(only personal-profile widgets appear); the launcher asks the app and Android
for anything it needs. After that it moves, resizes and removes like any other
tile. Each preset owns its Android widgets, so a layout copied into another
preset (duplicate, reset, or a preset following default) shows those slots as
`set up` until the user binds them there. The app owns the widget's contents:
owl can't draw it or change what it shows, and scripts can't bind it.
`widgets.android-frame` and `widgets.android-colors` in style.toml choose
whether it gets the launcher's outer frame and the Material color overrides;
both are on by default.

On a foldable, the cover screen has pages of its own, under `[cover]`: the
same tiles, placed for a screen a third as tall. The pages at the top say
what's on home; `[cover]` only says where it goes there. A tile left out of
`[cover]` keeps its place on the cover screen, and without the section the
cover screen starts from the pages at the top, each tile at its own size and
what doesn't fit on to the next page. The launcher writes the section the
first time it's shown on the cover screen; deleting it starts over.

```toml
[cover]
columns = 6

[[cover.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 3, h = 3 },
  { widget = "20-fetch.owl", x = 3, y = 0, w = 3, h = 3 },
]

[[cover.page]]
tiles = [ { widget = "45-terminal.owl", x = 0, y = 0, w = 6, h = 3 } ]
```

A Fold's unfolded inner screen shows home's pages two side by side. With
`home.unfolded-layout = true` in style.toml it has pages of its own instead,
under `[unfolded]`, the same way as `[cover]`: one wide page whose tiles can
span the hinge, on a grid of `home.unfolded-columns` (12 by default). The first
time it shows, it starts from the pages at the top as it showed them, pages 1
and 2 side by side as its page 1, 3 and 4 as page 2; after that the two go
their own ways.

```toml
[unfolded]
columns = 12

[[unfolded.page]]
tiles = [
  { widget = "10-today.owl", x = 0, y = 0, w = 6, h = 3 },
  { widget = "45-terminal.owl", x = 6, y = 0, w = 6, h = 6 },
]
```

## Presets

A preset is the launcher's whole look in one folder: its colors and pictures, its style, home's layout and its
widgets. They live in `~/.config/nebulauncher/presets/<name>/`:

    ~/.config/nebulauncher/presets/<name>/
      colors.toml                    the palette, in Omarchy's format (accent, background, foreground, color0-15, …)
      backgrounds/                   its pictures (jpg, png, webp); pictures added in settings › style go here
      preview.png                    optional: its card in settings › style, else its first picture
      btop.theme, neovim.lua, …      optional: Omarchy theme files for Linux apps, as in an Omarchy theme folder
      style.toml                     the look: wallpapers, fonts, gaps, borders, corners, icons, bars, grid, gestures
      layout.toml                    home's pages and where each tile sits, as above
      widgets/*.owl                  its widgets, faces, panels, strip and key bar
      starship.toml, fastfetch.jsonc, about.txt   Linux's prompt, fastfetch and about text, if they differ
      .setup.json                    widgets kept as this launcher ships them, by name (so updates reach them)
      .old/<date-time>/              setups put aside by "reset to default" and "make default"

- **`default`** comes with the launcher (Tokyo Night's colors and one picture) and can't be renamed or removed. It is
  also the fallback: whatever another preset lacks comes from `default`, file by file for colors.toml, style.toml,
  layout.toml and the Linux files, as a whole for backgrounds/ and for widgets/ with `.setup.json`. The launcher fills
  default's setup with the phone's the first time it starts without one. A preset without `drawer.owl`,
  `keybar.owl` or `strip.owl` gets the stock one.
- **Per preset:** every style.toml setting but `preset` and this device's own (`terminal.built-in`,
  `terminal.text`, `terminal.keyboard-suggestions`, `window.keyboard-button`, `home.single-page`,
  `home.cover-screen`, `home.unfolded-layout`, `home.app-animation`), which a preset's style.toml leaves out; a
  setting it leaves out takes its default. `background` names one of its pictures; without it the preset shows its
  first. Its pictures belong to the preset itself, not to its setup: a style.toml holding only `background` and a
  `lock-wallpaper` that names a picture (or `"background"`) still counts as "same as default", and reset to default
  and make default leave those two lines where they are. `home.strip` and `keybar.file` pick which file is the strip and the key bar, so a preset can bring its own
  under another name (a file name in the widgets folder ending in `.owl`, no path).
- **Shared by all presets:** owl apps (`app "…" { }`), animated wallpapers (`wallpaper "…" { }`), the values widgets
  remember (dock apps, drawer folders, a weather city) and files starting with a dot.
- **Switching** (a card in settings › style, the home menu, or changing `preset` in style.toml) first saves what
  changed on the phone into the preset it leaves: only the files that changed, and a preset that showed default's
  setup gets setup files of its own. Then the picked preset's widgets replace the preset-owned ones in the widgets
  folder, its layout.toml is applied and its style settings set. So for the preset that's on, edit the live files
  (style.toml, layout.toml, the widgets folder); for another one, edit its folder. A widget a preset doesn't have
  keeps its values and its place on home for when it's back.
- **Settings › style** manages them: **duplicate** saves the phone's setup into the current preset and copies its
  whole folder under a new name, then switches to the copy; **rename** and **remove** (it asks first, and switches
  to default) are there for every preset but default. A preset with no setup files of its own says "same as
  default"; one with them has **reset to default**, which moves its setup files to `.old/<date-time>/` and puts up
  default's, and **make default**, which moves default's setup files to `default/.old/<date-time>/`, makes this
  preset's setup the default and moves its own to its `.old/`, so it follows the default from then on; nothing on
  screen changes. Colors, pictures and Linux theme files stay where they are.
- **New preset:** duplicate one in settings › style, or make a folder here with a `colors.toml` (an Omarchy theme
  folder works as it is) and pick it. A name is lower case letters, digits and `. _ + -`, not starting with `.`, `+`
  or `-`.

Linux follows the preset as it followed an Omarchy theme: the launcher writes its colors and Omarchy files into
`~/.local/state/omarchy/current/theme/` (templates fill in the rest), its name into
`~/.local/state/omarchy/current/theme.name` and links its picture as `~/.local/state/omarchy/current/background`.
Then it runs Omarchy's theme hooks as `omarchy-hook theme-set <preset>` would: `~/.config/omarchy/hooks/theme-set`
if it exists, then each file in `~/.config/omarchy/hooks/theme-set.d/` in name order (`*.sample` skipped), with bash,
the preset's name as `$1`, no input and 30 seconds each. Their output is discarded, and failures only reach the
launcher's log. Use them rather than polling for preset changes from a widget.

## From scripts

Anything in this system (a script, a cron job, a pacman hook, an agent) can reach a running widget:

```
$ owl-send build.owl set status passing     # sets the state `status`; a value that parses as JSON is JSON
$ owl-send build.owl set info - < info.json   # the value from stdin
$ owl-send build.owl refresh                  # runs its sources now
```

It waits for the launcher's answer and exits 1 if the widget isn't running or has no such
state. Setting a state works like a tap setting it: what reads it redraws, and triggers run.
For data a script writes anyway, a `file(...)` source is the other way: it updates the moment
the file changes.

```owl
widget "build" {
  meta { owl: 4 }
  state status = "unknown" persist
  source log = file("~/.cache/build.log")
  Column {
    Text { text: "build ${status}"; color: status == "passing" ? green : status == "failing" ? red : muted }
    Text { text: last(lines(log)) ?? "no log yet"; style: small; maxLines: 3 }
  }
}
```
