# 🌌 Nebulauncher

An Android home screen with the look of [Omarchy](https://omarchy.org), presets for your whole setup, and an optional
Arch Linux ARM system next to your phone apps. No root needed.

> 🍴 **A fork of [Omalauncher](https://github.com/SimonSchubert/omalauncher) by Simon Schubert.** The launcher, its
> Linux system and its widget language are his work; Nebulauncher builds on it under the same MIT license. It's an
> independent fork, not affiliated with or endorsed by Omalauncher.

## ✨ What's different

- 🎨 **Presets instead of themes**: one folder holds the whole look: colors, wallpapers, style, home layout and
  widgets. `default` comes with the app and fills in whatever a preset leaves out.
- 🧹 **No bundled themes**: Omarchy's themes and the theme catalog are gone. Duplicate `default` in settings › style,
  or drop an Omarchy theme folder into `~/.config/nebulauncher/presets`.
- 🔕 **Quiet**: no update check, announcements or GitHub chips.
- 🚫 **No store**: widgets and apps are your own files, not installed from a marketplace; pass widgets on as links or
  QR codes.
- 🎙️ **No mic**: the voice features are gone, so the launcher doesn't use or ask for the microphone; prompts are typed
  into the bar.
- 🩹 **Fixes**: a handful of bug fixes and pull requests from Omalauncher's contributors that aren't in Omalauncher yet.

## 🚀 Features

- 🧩 **Widgets** in OWL, a small language you can edit on the phone
- 🧭 **Phone sensors**: widgets read the compass, steps walked today, barometer, light, temperature, humidity, shakes and
  spin, and agents in Linux can read the environment sensors and steps too
- 🐧 **Linux, optional**: pacman and the AUR, Linux apps in their own windows, terminal widgets, a file manager, GPU
  acceleration on Mali and Adreno 6xx+
- 🤖 **Coding agents**: the bar sends a prompt to Claude Code, Codex, Copilot, opencode and others
- 🔒 No account, no ads, no tracking

📱 Needs an arm64 phone with Android 10 or newer.

## 🛠️ Building

```sh
./scripts/fetch-proot.sh                       # proot, needs bsdtar and python3
./scripts/fetch-ghostty-vt.sh                  # the built-in terminal, needs the NDK
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

🔑 Without a key of your own the release APK is signed with the debug key. To sign with yours, set `release.storeFile`, `release.storePassword`, `release.keyAlias` and `release.keyPassword` in `local.properties`, or `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` in the environment. Android only installs an update signed with the same key as the installed app.

🧪 Tests: `./gradlew :owl:test :app:testDebugUnitTest`

## 📚 Docs

- [docs/USAGE.md](docs/USAGE.md): the bar, the `nebulauncher` command, phone files, keyboard and gamepad
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): the compositor, rendering, GPU acceleration, updates
- [app/src/main/assets/widgets/README.md](app/src/main/assets/widgets/README.md): the widget language
- [AGENTS.md](AGENTS.md): working on the code

## 📜 License

MIT, see [LICENSE](LICENSE): © Simon Schubert and contributors (Omalauncher), © starsnbytes (Nebulauncher).
Agent logos, fonts and the default preset's colors and wallpaper have their own licenses, listed in
[THIRD_PARTY.md](THIRD_PARTY.md). The app also ships proot (GPL-2.0, built from Termux's source with `patches/proot`),
talloc and libandroid-shmem (LGPL-3.0, BSD-3-Clause) and libghostty-vt (MIT), listed under settings › licenses.

Not affiliated with Omalauncher, Omarchy, Arch Linux, or the makers of the coding agents it installs.
