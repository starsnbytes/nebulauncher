# Changelog

The most important changes in each release.

## Unreleased

Nebulauncher's first version, forked from Omalauncher 1.21.0 by Simon Schubert. OWL level 32 shipped there.

- Presets replace themes: a preset is the whole look of the phone, its colors, backgrounds, style, home layout and
  widgets, in its own folder under `~/.config/nebulauncher/presets/`. The `default` preset comes with the launcher and
  fills in whatever another preset leaves out. Settings › style lists the presets, and duplicates, renames, removes or
  resets them, or makes one the default.
- Omarchy's themes and the theme catalog are no longer part of the launcher.
- The app is `dev.nebulauncher`, its command in Linux `nebulauncher`, and its settings in Linux are in
  `~/.config/nebulauncher`.
- No update check, announcements or GitHub chips.
- A battery widget shows the phone charging rather than "full in 0s" while Android has no estimate.
