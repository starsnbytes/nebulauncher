# Third-party material

Nebulauncher is a fork of [Omalauncher](https://github.com/SimonSchubert/omalauncher) by Simon Schubert,
MIT, Copyright (c) 2026 Simon Schubert and contributors.

The MIT license in [LICENSE](LICENSE) covers Nebulauncher's own code and artwork, Omalauncher's included.
It does not cover the files below, which stay under their owners' terms.

## Coding agent logos

`art/icons/agent-*.svg`, and the PNGs rendered from them in
`app/src/main/assets/icons/agent-*.png` and `app/src/main/res/drawable-nodpi/agent_*.png`.

The marks are trademarks of their owners. They are used only to identify each
agent in the launcher, which is not affiliated with or endorsed by any of them.

| File | Mark | Owner | Source of the drawing |
|---|---|---|---|
| `agent-claude` | Claude | Anthropic | [simple-icons](https://github.com/simple-icons/simple-icons) (CC0-1.0) |
| `agent-codex` | OpenAI | OpenAI | simple-icons (CC0-1.0) |
| `agent-copilot` | GitHub Copilot | GitHub | simple-icons (CC0-1.0) |
| `agent-cursor-agent` | Cursor | Anysphere | simple-icons (CC0-1.0) |
| `agent-agy` | Antigravity | Google | [@lobehub/icons](https://github.com/lobehub/lobe-icons) (MIT) |
| `agent-grok` | Grok | xAI | @lobehub/icons (MIT) |
| `agent-opencode` | opencode | opencode | @lobehub/icons (MIT) |
| `agent-pi` | Pi | pi.dev | drawn for Omalauncher, a π in the colors of Pi's mark |
| `agent-crush` | Crush | Charm | redrawn from Charm's logo |
| `agent-hermes` | Hermes | Nous Research | the Hermes Agent app icon (MIT) |
| `agent-omp` | Oh My Pi | can1357 | [oh-my-pi](https://github.com/can1357/oh-my-pi)'s icon (MIT) |
| `agent-ori` | OpenRouter | OpenRouter | @lobehub/icons (MIT) |
| `agent-muse` | Meta | Meta | @lobehub/icons (MIT) |
| `agent-kimi` | Kimi | Moonshot AI | @lobehub/icons (MIT) |
| `agent-qwen` | Qwen | Alibaba Cloud | @lobehub/icons (MIT) |
| `agent-mcode` | MiniMax | MiniMax | @lobehub/icons (MIT) |
| `agent-kiro-cli` | Kiro | Amazon Web Services | @lobehub/icons (MIT) |
| `agent-kilo` | Kilo Code | Kilo Code | @lobehub/icons (MIT) |
| `agent-devin` | Devin | Cognition | @lobehub/icons (MIT) |
| `agent-amp` | Amp | Amp | @lobehub/icons (MIT) |
| `agent-commandcode` | Command Code | Command Code | @lobehub/icons (MIT) |

## Fonts

`app/src/main/res/font/nerd_symbols.ttf`: symbols from
[Nerd Fonts](https://www.nerdfonts.com) (MIT), [Weather Icons](https://erikflowers.github.io/weather-icons/)
(SIL OFL 1.1) and [Material Design Icons](https://pictogrammers.com/library/mdi/) (Apache-2.0).

`app/src/main/res/font/noto_symbols.ttf`: a subset of [Noto Sans Symbols 2](https://github.com/notofonts/symbols)
(SIL OFL 1.1), Copyright 2022 The Noto Project Authors.

## Default preset

`app/src/main/assets/presets/default/colors.toml` is Omarchy's Tokyo Night palette from
[Omarchy](https://github.com/omacom/omarchy), and `app/src/main/assets/presets/default/backgrounds/1-liftoff.webp`
is Tokyo Night's liftoff wallpaper from [omarchy-themes-backgrounds](https://github.com/omacom/omarchy-themes-backgrounds),
both MIT, Copyright (c) David Heinemeier Hansson. The configs, theme templates and bash setup the launcher downloads
into Linux (`app/src/main/assets/omarchy-files.txt`) come from Omarchy too, under the same license.
Nebulauncher is not affiliated with Omarchy.

## Digital eye wallpaper

`app/src/main/assets/widgets/wallpaper-digital-eye.owl`: by daniil43ru, MIT, from their
[face of the same name](https://github.com/SimonSchubert/omarchy-widgets/tree/main/faces/daniil43ru/digital-eye)
in the widget store. Its digits are a picture rendered from [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono)
(SIL OFL 1.1), Copyright 2020 The JetBrains Mono Project Authors.

## Mesa

`app/src/main/assets/mesa-zink/mesa-zink.tar.xz`: [Mesa](https://mesa3d.org) 26.2.4 with
`scripts/mesa/0001-egl-wayland-keep-zink-on-shm.patch` and
`scripts/mesa/0002-zink-acquire-swapchain-resolve-before-use.patch`, built by `scripts/mesa/build-aarch64.sh`.
Mesa is mostly MIT, with other files under the permissive licenses in its `licenses/` directory.
The archive also carries [wayland-protocols](https://gitlab.freedesktop.org/wayland/wayland-protocols) (MIT).
It is installed into the Linux guest when GPU acceleration is turned on, for Mali and Adreno GPUs alike.
The Vulkan driver under it is downloaded at that point, not shipped: PanVK for Mali and Turnip for Adreno,
both Mesa builds (`linux/GpuDrivers.kt` pins their URLs).

## Bundled at build time

`scripts/fetch-proot.sh` builds pinned versions of PRoot (GPL-2.0, Termux's fork),
talloc (LGPL-3.0) and libandroid-shmem (BSD-3-Clause) from source; they are not in this
repository. The app lists every component it ships, with its license, under
settings › licenses (`ui/settings/LicensesScreen.kt`, texts in `app/src/main/assets/licenses/`).
