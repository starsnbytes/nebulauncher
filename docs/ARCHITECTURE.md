# Architecture

How Nebulauncher is put together, for anyone working on it.

An Android home-screen launcher that runs Arch Linux ARM under proot and acts
as its Wayland compositor. The home screen (widgets, pinned apps, the bar
and its app list) is Jetpack Compose; every Linux window opens as its own Android task,
so it gets a Recents card and behaves like a separate app.

Linux is optional. Without it the launcher still has its presets (colors,
wallpapers, style, layout and widgets), Android apps from the bar and the widgets that don't run commands.
Everything else is offered as an install from settings › linux and wherever
it appears: Linux apps, terminal widgets, coding agents, pacman and Files.
Widgets that need Linux (`Program.needsLinux`: cmd, stream and file sources that aren't `optional`, `Terminal`,
run/terminal/app actions, `requires`) show as placeholders in their cells until
it's installed. Removing Linux deletes `files/arch` only.

Launcher data that the guest also uses lives outside the rootfs and is bound
into it by proot (`storage/LauncherData.kt`), so installing or removing Linux
never touches it: `files/omarchy` is `~/.local/share/omarchy` and
`files/widgets` is `~/.config/nebulauncher/widgets`.

## Source layout

Paths are under `app/src/main/kotlin/dev/nebulauncher/` unless they start with
a module folder; the OWL language is under
`owl/src/main/kotlin/dev/nebulauncher/widgets/`.

- the package root: the `Application`, `Runtime` (the one object that holds
  the launcher's services and wires them together), and the activities and
  services the manifest names (but `preset/OmarchyWallpaperService`
  and `widgets/runtime/MediaListener`). Their class names are public (the home-screen
  choice, the wallpaper set in Android, pinned shortcuts, `am start`), so they stay where they are
- `app/src/main/cpp/wlbridge.c`: JNI for unix sockets with fd passing, shm
  mapping, per-surface pixel stores, and compositing them into a window's
  `ANativeWindow`
- `app/src/main/cpp/scene3d.c`: a 3D scene's work per triangle, a port of the
  Kotlin in owl's `Space3d.kt` that gives the same numbers (`SceneNativeTest`);
  `Scene3d` takes it as its `SceneKernel` and works without one
- `app/src/main/cpp/mesh3d.c`: building a mesh (smooth corner normals, the
  `Bsp` tree, reading OBJ files), in the same library; owl's `MeshKernels`
  holds it, set in `App`, and the Kotlin it ports runs where it isn't set
  (`MeshNativeTest`). The native tests build the C for the machine they run
  on (`HostNative`) and are skipped without a compiler
- `app/src/main/cpp/pixels.c`: frost's blur and icon masks, with the Kotlin
  kept as the fallback (`PixelsNativeTest`)
- `app/src/main/cpp/procstat.c`: `ProcShim`'s count of CPU time, with the
  Kotlin kept as the fallback (`ProcStatNativeTest`)
- `app/src/main/cpp/pty.c` and `vt.c`: the built-in terminal's pseudo-terminal and its screen,
  libghostty-vt (`scripts/fetch-ghostty-vt.sh`); without that library `noterminal.c` stands in and
  there is no built-in terminal
- `app/src/main/cpp/aap.c`: the classic L2CAP socket `android.airpods` talks AAP on
- `terminal/`: the built-in terminal's session, pty and screen (`TerminalSession`, `PtyNative`,
  `Vt`) and its keys; `ui/terminal/` draws it (`NativeTerminalView`, the glyph atlas, box drawing)
- `wayland/`: the Wayland server in Kotlin (wl_compositor, wl_shm,
  wl_subcompositor, wl_seat, wl_output, wl_data_device_manager, xdg_wm_base, xdg-decoration,
  KDE server decoration, and
  text-input-v3 for where a client's text cursor is and for the phone IME's composing text) and
  `WindowRenderer`, which draws one window into its activity's SurfaceView
  (or, for a widget's `Terminal`, into a TextureView in the tile)
- `linux/`: proot, the rootfs setup and its update steps, pacman, coding
  agents, and the bridges to Android (audio, URLs, /proc)
- `ui/`: Compose. The package itself holds what every screen shares (the
  palette, panels and dialogs, icons, key focus, the keyboard); `home/` is the
  home screen, the bar and its app list, folders and tiles; `settings/` the
  settings pages and first-run setup; `files/` Files and the editor;
  `sharing/` sharing a widget as a link or QR code and opening shared widgets; `voice/` the Voice screen
- `voice/`: what Voice runs on: its session with an agent, the agents' links,
  speech to text (the phone's recognizer or Parakeet) and text to speech
- `apps/`: the phone's Android apps, their shortcuts, usage and icon packs
- `net/`: HTTPS with pinning, WebSocket, the local network
- `storage/`: the launcher's own data directories (`LauncherData`) and the
  phone's folders and shared storage that Files and Linux reach
- `system/`: small Android helpers (notifications, broadcasts, permissions,
  URLs and sharing, the app language)
- `widgets/`: the widget engine (`render/` draws nodes, `runtime/` holds a
  running widget and its `android.*` sources); the language itself, its
  compiler (`lang/`) and the sharing helpers (`sharing/`) are in the `owl` module.
  A widget's state and sources live in its `WidgetInstance`, which runs while
  its page or a neighbour is on screen, but the pager composes only the pages
  near the current one (`PAGES_KEPT_EITHER_SIDE`, see Launcher performance): a
  node drawn in Kotlin loses its `remember` state once its page is further away,
  and keeps anything lasting in the instance
- `preset/`: presets and the style: `PresetStore` (switching, wallpapers),
  `PresetDirs`/`Preset` (the folders), `PresetSetups`/`SetupFiles` (a preset's
  style, layout, widgets and Linux extras), `GuestPresetConfig` (what Linux gets,
  in Omarchy's places) and `StyleStore` (style.toml), and `OmarchyWallpaperService`, the live wallpaper
- `upgrade/`: how installs follow app updates (see below)

## Rendering

A client's commit copies only the damaged rectangles of its shm buffer into
the surface's pixel store, outside the server lock, and hands the buffer back
right away. Each window's `WindowRenderer` runs on its own thread: at vsync it
snapshots the surface tree, redraws only the dirty region of the SurfaceView
(everything, if a surface moved or appeared), posts, and then sends the frame
callbacks. The SurfaceView has a few buffers that take turns, and the whole
window is locked each time: locking only the dirty region makes Android copy
the rest of the frame from the buffer on screen, which cost more than the
drawing. `BufferDamage` keeps what each buffer missed while the others were
drawn, and that is what gets repainted. Hidden windows get no frame callbacks, so their clients stop
drawing.

## Launcher performance

These look like they could be simpler, and each was slower that way. Measure on
a device with a release build before changing one.

- **Home's pager** (`PAGES_KEPT_EITHER_SIDE`, `ui/home/HomeGrid.kt`) keeps two
  pages either side, swiping or not. A page coming into that reach starts empty,
  and `TilesMadeOutOfSight` adds its tiles one per frame once home rests; a page
  in sight has all of its tiles at once. Making whole pages dropped a frame in
  nearly every swipe: with one page during a swipe and two at rest, the swipe's
  end made the second one in 20-30 ms on a Pixel 10. One tile a frame took the
  time a swipe between tile pages runs late from 17 ms to 2. Four pages either
  side swiped as well, but coming home and unlocking took 3-4 ms longer.
- **What `HomeGrid` is given** stays the same object between recompositions:
  the double-tap action (`ui/home/Home.kt`) and the page curl's modifier are
  remembered. A new one each time recomposes the whole grid, and restarts the
  curl's finger tracking partway through a swipe.
- **The drawer** (`DesktopScreen`, `ui/home/Launcher.kt`) stays composed after
  its first opening, upright and in landscape, so both go through the same
  `Column`. Building its list on each opening held a Galaxy Tab A8's first frame
  for 120-220 ms. It's also made three seconds after home starts, while home
  rests: the first opening's worst frame on a Pixel 10 went from 34 ms to 17.
- **A `Shader` node** (`ShaderNode`, `widgets/render/Canvas.kt`) always has a
  graphics layer. One that reads `time` redraws every frame, and without a layer
  of its own so does everything around it. One that doesn't is kept in an
  offscreen layer, so its pixels are computed again only when what it draws
  from changes.
## Page curl

`home.page-turn = "curl"` turns home's pages like sheets of paper; Android's
animation setting switched off keeps them flat. It's all in
`ui/home/PageCurl.kt`, drawn over the same `HorizontalPager` that slides the
pages flat:

- `CurlSheet` is the paper: springs move its progress from 0 (flat on the right)
  to 1 (turned over), and `build` bends a mesh to match. The constants at the
  top of the file set how it feels.
- `CurlTurnMachine` decides which sheet (`leaf`) turns, whether the finger or
  the pager leads it, and which page it lands on. Like `CurlSheet` it needs no
  Android, so `PageCurlTest` plays whole swipes through it. A wrong landing or a
  jump gets a test there first.
- `CurlOutline` projects the mesh to the screen and finds the fold, and
  `CurlPainter` draws the front and back of the sheet around it.
- `PageCurlStage` ties these to the pager. Each page records into a
  `GraphicsLayer`; while a sheet turns, the pages are held in place and drawn
  from there, and the turning one from a bitmap of its layer. If that bitmap
  fails, this swipe is flat. `CurlFling` brings the pager to the page the sheet
  lands on.

Unfolded, where two pages show side by side, the sheet turns around the middle
and its back is the next spread's left page. Otherwise it turns around the
screen's left edge and its back is the theme's background. `PageCurlTest` covers
the sheet, outline and turns, not the painting: check that on a device.

## Browser tiles

A widget's `Browser` node draws an Android System WebView inside the tile
(`ui/BrowserView.kt`), not a client of the Wayland compositor. Nothing runs in
the guest, so a file with a Browser needs no Linux, and its frames go into the
tile the way any other view's do. What the page may reach is decided there and
nowhere else: https only, no file or content access, script and DOM storage only
when the node asks for `js`, and no JavaScript bridge. Every Browser in the app
shares one WebView profile, so cookies and sign-ins are shared between tiles.
Home's input owner, `TerminalTiles`, takes a Browser tile in as it takes a
terminal: the page's view takes no touch until the tile is tapped
(`TileWebView.dispatchTouchEvent` says so), so a swipe still turns the page and
a long press still lifts the tile. The tap that gives it the tile, a tap
outside it, a page turn and Back are the same code path a terminal's and a
widget's text field are, and the page is what the home screen lifts above the
keyboard. A field in the page keeps the WebView's own IME connection.

## GPU acceleration

Opt-in, in settings › linux. The device node picks the driver. Mali (v10+:
Pixel 7 and newer, recent MediaTek) uses the pinned PanVK-kbase driver on
`/dev/mali0`, from zenithblue-oss/panvk-kbase-android. Adreno 6xx and newer
use the pinned Turnip KGSL driver on `/dev/kgsl-3d0`, the Arch
`vulkan-freedreno` package from lfdevs/mesa-for-android-container
(turnip-26.3.0-devel-20260824). The model comes from
`/sys/class/kgsl/kgsl-3d0/gpu_model`. An older Adreno, or a model that cannot
be read, is not offered. Arch's own Mesa talks to DRM, so it would not see
`/dev/kgsl-3d0`. Both blobs are checked against their sha256 and installed
under `/usr/local`, and both ICD manifests live under
`/usr/local/share/vulkan/icd.d`, which pacman does not own. A download that
fails deletes its temp files on the way out. Turning one on also installs
Mesa and the Vulkan loader with pacman. OpenGL is zink. On both Adreno and Mali the guest
uses a patched Mesa 26.2.4 (`scripts/mesa/0001-egl-wayland-keep-zink-on-shm.patch`, and
`0002-zink-acquire-swapchain-resolve-before-use.patch` for zink acquiring a swapchain image it hasn't):
the compositor only offers `wl_shm`, stock Mesa clears zink after the Wayland
DRM path fails, and the shm buffer stays black while frames still count.
`MESA_LOADER_DRIVER_OVERRIDE=zink` keeps zink set so kopper presents through
Vulkan WSI. The patched libraries live under `/usr/local/omalauncher-mesa`,
off the default linker path. Frames still arrive as wl_shm buffers
(`MESA_VK_WSI_DEBUG=sw`), so the compositor is the same either way.

`linux/Gpu.kt` only switches guest apps to the GPU (`Proot.graphicsEnv`)
after a check passes (vulkaninfo finds PanVK or Turnip, eglinfo gets zink),
and checks again after every system update; if that fails, the ICD manifest
is removed and apps render in software (llvmpipe). Software mode sets `LIBGL_ALWAYS_SOFTWARE=1`, and `VK_ICD_FILENAMES` and `VK_DRIVER_FILES` to
lavapipe's manifest alone (`LAVAPIPE_ICD`), so the loader does not scan the default ICD
directories and a GPU driver left behind can't be picked, while Vulkan apps still run on the CPU. The loader prefers `VK_DRIVER_FILES`, so turning the GPU on
sets both names to the real manifest. The check unsets the software values
before it exports those. Settings offers a
retry. One app can opt out with `GALLIUM_DRIVER=llvmpipe app`. Terminal apps
(foot) draw on the CPU and
don't change.

## Updates

The app writes into the rootfs and keeps state of its own, so an update must
reach existing installs without breaking them. There are four mechanisms:

- **Rootfs steps** (`linux/Bootstrap.kt`): an ordered list of idempotent steps
  (`/etc` configuration, packages, the keymap).
  Each one's id is recorded once it succeeds (`files/rootfs-steps.json`). To
  change what a step does on existing installs, give it a new id, for example
  `packages-1` → `packages-2` after changing the package list. A fresh install
  runs every step in the background, with progress in settings › linux and
  the notification. After an update, new offline steps before the first pending network step run before Linux
  starts, and steps that need the network run in the background. Their progress and failures show in settings, and they retry on
  the next start.
- **Launcher-provided files** (`upgrade/ManagedFiles.kt`): shims, desktop
  entries, default configs, default widgets, the style defaults and the widget docs. Every file written is recorded
  with its hash: the launcher's own (default widgets) in
  `files/launcher-managed.json`, the guest's in `files/managed.json`, which
  only syncs while Linux is installed and is forgotten with it.
  - `Owned` files (plumbing) always match the APK.
  - `Seeded` files are defaults the user may edit. They are updated only while
    unchanged since we wrote them, and never brought back once deleted.
  - Files dropped from the APK are deleted if they're unchanged.
  - The sync runs on every start and only hashes files when nothing changed.
- **Saved data** (`upgrade/Versioned.kt`): preferences and JSON files are
  stored as `{"v": N, "data": …}`. A format change bumps `N` and adds a
  migration step to the reader. Entries are parsed one at a time, so a bad
  one is skipped instead of losing the rest. `style.toml` has its own
  `version` and `StyleFile.MIGRATIONS`, which start at version 2
  (`StyleFile.OLDEST`); an older file reads as version 2.
- **Widgets**: `Compiler.LEVEL` in the owl module is the language version.
  Widgets that need a newer one declare `meta { owl: N }`. An older launcher
  then shows "needs a newer launcher" instead of failing. Bump the level with
  every addition a widget could depend on.

**System updates** (`linux/SystemUpdates.kt`) are the user's own: pacman
packages and the tools mise installed (the coding agents). The launcher
checks at most every 6 hours while it's on screen: pacman against a private
copy of the databases in /tmp, so the real ones and pacman's lock are
untouched, plus `mise outdated`. When updates are pending, a dot shows on the
app list's settings gear. "update all" in settings runs `pacman -Syyu` and then
`mise upgrade` as one job. Nothing updates automatically.

**The launcher itself** updates through whatever installed it; it never checks
for a newer version on its own.

Pinned version: `OmarchyRelease.RELEASE`, the Omarchy commit whose configs,
the theme templates the guest reads (`default/themed/*.tpl`) and bash setup the guest gets.
Changing it makes every install download them again on its next start
(`PresetStore.ensureRelease`, with or without Linux); rerun
`scripts/fetch-preset-colors.sh` with it, which lists those files in
`assets/omarchy-files.txt` (fetched one by one, keeping what arrived across
interrupted attempts) and refreshes the default preset's colors and wallpaper
in `assets/presets/default/`.

## Presets

A preset is a folder in `files/presets/<name>/`, which the guest sees as
`~/.config/nebulauncher/presets/<name>/`: `colors.toml`, `backgrounds/`,
optional Omarchy theme files for Linux apps and `preview.png`, and the setup
(`style.toml` with the per-preset keys, `layout.toml`, `widgets/`,
`.setup.json`, the Linux extras, `.old/<stamp>/`). `default` ships in
`assets/presets/default/` and is the fallback for whatever another preset
lacks (`backgrounds/` and `widgets/` as a whole, the rest file by file); its
setup is seeded from the phone's once widgets and layout loaded. Which preset
is up is `preset` in `style.toml`; which one's setup is live is
`files/presets.json`. A switch (`PresetStore.switchTo`, serialized in the
store's scope) saves the live setup into the preset left, puts up the picked
one's, shows its colors and background, and writes Omarchy's
`~/.local/state/omarchy/current/{theme/,theme.name,background}` before running
the theme-set hooks.

Guest processes die with the app, so the Wayland protocol, the socket and the
guest environment carry no state across an update. A guest command's leftover
children die when it exits (`--kill-on-exit`), except an app's, whose command
may only start it (`Proot.process`, `Runtime.launchApp`).

Settings › Linux can stop an installed Linux (`Runtime.stopLinux`): every
guest process is killed, the foreground service goes, and `Proot.process`
refuses to start another until it's started again. The `linux_stopped`
preference keeps it stopped across restarts; meanwhile the Wayland server and
the bridges stay up, and whatever needs Linux opens its settings.

## Native Android widgets

Home's layout may also hold an installed app's own widget as
`{ androidWidget = "slot", provider = "package/.Widget" }`. The layout stores
stable slot names and providers, never `AppWidgetHost` ids. `NativeWidgets`
owns the app's one host and a device-local, owner-scoped ledger in
`no_backup/native-widgets.json` mapping (preset, slot) to provider and host id.
Bindings never move between presets with a layout: another preset with the
same slot name is unbound, and duplicate, reset and default-following layouts
show `set up` placeholders. Only personal-profile providers are listed and
bound. `HomeStore` syncs the active owner's placements on startup and every
layout apply, and `PresetStore` callbacks rename or release owners for preset
rename/remove/reset/make-default and clear the target of a duplicate. Inactive
presets keep their bindings across switching. Adding and binding use the
personal picker, `bindAppWidgetIdIfAllowed`, the system bind screen when
permission is needed, and `AppWidgetHost.startAppWidgetConfigureActivityForResult`.
Host views render through `AndroidView` in `ui/home/Home.kt`, with a
focus-detach safeguard when Compose removes them. `widgets.android-frame` and
`widgets.android-colors`, both on by default, control the tile frame and the
API 31+ Material color overrides.

## Speech

`voice/Speech.kt` turns speech into text for Voice, the prompt bar and
widgets' dictation. It listens with Parakeet (`Parakeet.kt`) when the user has
downloaded it in the voice settings and the language is one of its 25;
otherwise with the phone's recognizer: Google's on-device one first, then the
default `RecognitionService`, then a "speak now" screen. Parakeet is NVIDIA's
Parakeet TDT 0.6B v3 run by sherpa-onnx on the CPU: the launcher records the
microphone itself, Silero VAD splits phrases and each is decoded whole, with
the unfinished phrase decoded again for the live text. `ParakeetModel.kt`
downloads its 670 MB (resumable, SHA-256 checked) into `noBackupFilesDir`.
sherpa-onnx isn't on Maven: `scripts/fetch-sherpa.sh` builds its AAR from
source into the gitignored `app/libs`, linked against onnxruntime's Android
release. The model loads on a tap with the microphone
already open, and stays loaded while Voice is in sight.

## Where to change what

Each recipe lists what a complete change touches. Tests go next to the code
they cover, in `owl/src/test` or `app/src/test`.

- **A native Android home widget**: the host and per-preset ledger in
  `widgets/NativeWidgets.kt` and `NativeWidgetOwnership.kt`; layout syntax in
  `HomeFile.kt`; placement and saving in `HomeStore.kt` and `WidgetEngine.kt`;
  the picker, host view and bind flow in `ui/home/` and `MainActivity.kt`;
  owner changes in `PresetStore.kt` and `Runtime.kt`; appearance flags in
  `Style.kt`.
- **A coding agent**: an `Agent` entry in `linux/Agents.kt` (with an
  `OwnInstaller` when mise has no package for it, like Hermes); its description
  as `linux_agent_<id>` in every `strings_linux.xml`; an SVG in `art/icons/`,
  turned into PNGs by `scripts/make-icons.sh`; an `activity-alias` in
  `AndroidManifest.xml` so its window gets its own icon and label; a case in
  `AgentsTest`. Voice talks to it only with an entry in `voice/AgentLink.kt`.
- **OWL syntax, a node or a builtin**: the compiler in `lang/` (`Schema.kt`
  for what's allowed where, plus `SINCE` with the level, `Compiler.kt`,
  `Builtins.kt`); drawing in `widgets/render/`; state in
  `widgets/runtime/WidgetInstance.kt`; the page in
  `assets/widgets/docs/` and the line in `docs/versions.md`; `LangTest`.
  See AGENTS.md for when to bump `Compiler.LEVEL`.
- **An `android.*` source for widgets**: a file in `widgets/runtime/`, wired in
  `WidgetServices.kt` and `WidgetInstance.kt`; its name in the compiler as
  above; `assets/widgets/docs/android.md`. If it reads something private, add
  a warning to `sharing/Review.kt` so shared widgets flag it. A new Android
  permission goes in `AndroidManifest.xml`, is asked through
  `ui/AskPermission.kt` and is listed on the permissions screen
  (`ui/settings/PermissionsScreen.kt`).
- **A style setting** (a key in `style.toml`): a `Setting` in `preset/Style.kt`,
  whose `doc` is what users and agents read in `defaults.toml`, and its place in
  `StyleFile.ALL`, next to the others of its section: a setting missing there is
  reported as unknown. Then a getter in `LauncherStyle` (`ui/Theme.kt`) if the
  UI reads it, its row in `ui/settings/StyleScreen.kt`, that row's text in every
  `strings_style.xml`, and a case in `StyleTest` for a new kind of value.
  The default keeps existing installs as they are. Renaming a key or changing
  what a value means takes a step in `StyleFile.MIGRATIONS`.
- **A stock widget** (`assets/widgets/*.owl`): these are `Seeded` files, so
  an edit reaches every install that hasn't changed its copy. Raise the
  `version` in its `meta { }` and keep its `strings { }` sets in every app language.
- **An `nebulauncher` command** (the guest's way to the phone): the script
  `assets/nebulauncher.sh` (its usage text and the argument check in its last
  `case`), the answer in `linux/PhoneBridge.kt` (the `when (args[0])` and
  `COMMANDS`, which `nebulauncher version` lists), the paragraph about it in
  the guest's AGENTS.md (`WidgetEngine.kt`) and the README.
  `NebulauncherScriptTest.commandsAgree` fails until the script, its usage and
  `PhoneBridge` list the same commands. Errors go back as `usage:`,
  `denied:` or `error:` answers, which the script turns into exit codes 2, 3
  and 1; keep those meanings, since scripts depend on them. Commands never
  ask for permissions.
- **UI text**: `res/values/strings_<area>.xml` and the same key in each
  `values-*` folder.
- **What Linux gets set up with**: a rootfs step in `linux/Bootstrap.kt` (a
  changed step needs a new id), or a file the launcher writes, listed in
  a `managed()` list (like the one in `linux/Agents.kt`, collected in
  `Runtime.kt`), synced by `upgrade/ManagedFiles.kt`. See "Updates" above.
- **A saved format** (preferences, JSON in `files/`): it is stored through
  `upgrade/Versioned.kt`: bump its version and add a migration; never drop the old reader.
