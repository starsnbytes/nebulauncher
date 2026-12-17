# Sharing

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

To share a widget you made, long-press it and tap **share**. That makes a link or QR code holding
the whole file, without its comments, after the `#` of
`https://simonschubert.github.io/omarchy-widgets/w#owl1.<data>` (raw DEFLATE, then unpadded
base64url), so it never reaches a server. One code holds about 2.9 KB of that, which most widgets
under 6 KB fit; a bigger file is uploaded publicly to dpaste.com for 7 days, and the code holds
`…/w#dpaste.<id>` instead. `page:` and `order:` are left out of what's shared, so it goes where the
receiver is. Scanning it opens the launcher, which lists every command the widget runs and flags
risky ones before it adds it as `shared-<name>.owl`: nobody reviewed it. On Omarchy, the Widgets
app's **Share…** shows the code, and `omarchy-widgets share` / `omarchy-widgets import` make and
read links.
