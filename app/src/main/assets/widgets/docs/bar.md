# The prompt bar

Part of the widget docs: README.md, one folder up, comes first, and paths here are from the widgets folder.

The prompt bar on home is where you type to find an app or ask the agent. What it holds can be a file of your own: a
`bar "…" { }` file (owl 33) in this folder, shown once `bar.file` in ../style/style.toml names it (a bare name ending
in `.owl`). Unset, the bar is the launcher's own: the agent's name and menu, the field with its hint, a clear button,
what Enter does and the microphone. The launcher's own also shows while the file is gone, isn't a `bar` file, doesn't
compile, or needs Linux while it isn't running; home's banner and settings › style › prompt bar say why. Settings ›
style › prompt bar › contents picks the file too. `examples/bar.owl` is the launcher's own bar written in owl: move it
up into this folder and set `bar.file = "bar.owl"` to start from it.

```owl
bar "plain" {
  meta { owl: 33 }
  source b = android.bar
  Row {
    fill: width
    align: center
    Input {
      weight: 1
      text: b.listening ? b.heard : query
      placeholder: b.hint
      fontSize: b.textSize
      underline: false
      onChange: bar("set", value)
      onSubmit: bar("submit")
    }
    if b.voice {
      Box { size: b.height; align: center; onTap: bar("listen"); onLongPress: bar("hold"); onRelease: bar("release")
        Text { text: b.listening ? "⏹" : "🎤" } }
    }
  }
}
```

The frame stays the launcher's: where the bar sits (`bar.position`), whether it shows on home (`bar.shown`), its
height (`bar.height`, the least it's tall; taller nodes make it taller, up to a third of the screen), its glass,
outline and corners (`bar.opacity`, `bar.frost`, `bar.border`, `bar.border-width`, `bar.corners`), the line that
shows how loud you speak while listening, the agents menu and the speech errors. The file draws what's inside the
frame. It takes no properties or handlers of its own and has no `screen { }`. In landscape the rail at the side stays
the launcher's own.

## The field

The bar's text is `query`, the same one the drawer reads (docs/panels.md). Keep the field on it: `text: query`, and
`onChange: bar("set", value)` hands every change back at once, so nothing typed is lost, and `onSubmit:
bar("submit")` does what Enter does in the launcher's bar. Keep the field one line: Enter in a field of more lines
starts a new line. The launcher focuses the file's `Input` itself: tapping the bar or swiping up focuses it and raises
the keyboard, and focusing it opens the drawer, as in the launcher's own bar; `focus:` does nothing here. Esc closes
the drawer; with a keyboard attached, Up, Down, Tab and Shift+Tab go to the drawer's `onKey` while the field is one
line, and Up or Tab in an empty field moves into the drawer. Back stops listening, then closes the drawer.

## What the bar knows

`source b = android.bar` works only in a bar file:

| field | |
|---|---|
| `hint` | what the empty field says: "listening…" while listening, else `bar.hint`, else the launcher's own hint |
| `enter` | what Enter does in words: the drawer's `enter` while it's open, else "⏎ ask" while the bar asks the agent, else "" |
| `asks` | whether the bar asks an agent (`bar.agent`) |
| `agent` | the default agent, `{bin, name, description, command, key, icon}` as in `android.agents`; null with `bar.agent = false` or no agent set up |
| `menu` | whether the agents menu is open |
| `voice` | whether there's a microphone: false with `bar.voice = false` or no speech recognizer on the phone |
| `opensVoice` | whether a tap on the microphone opens Voice, the agent talking back, rather than typing what's said |
| `listening` | whether the microphone is on |
| `heard` | what's heard so far while listening; it lands in `query` once listening ends |
| `level` | how loud, from 0 to 1, while listening |
| `open` | whether the drawer is open |
| `focused` | whether the field has focus |
| `top` | whether the bar sits at the top (`bar.position = "top"`), so menus open below it |
| `height` | `bar.height`, in dp |
| `textSize` | `bar.text-size`, in sp |

## What the bar does

`bar(word)` runs what the launcher's own bar runs, so `bar.agent = false` and `bar.voice = false` hold for a file
too: with the agent off nothing sends to it, and with the microphone off nothing listens.

| call | |
|---|---|
| `bar("set", text)` | puts `text` in `query`, as typing does; ignored while listening |
| `bar("clear")` | empties `query` |
| `bar("submit")` | Enter: the drawer's `onSubmit` first, then the agent, if the bar asks one |
| `bar("focus")` | focuses the field and raises the keyboard, which opens the drawer |
| `bar("listen")` | a tap on the microphone: listens and types what's said, or opens Voice (`b.opensVoice`); stops listening if it's on |
| `bar("hold")` | starts push to talk: listens, and sends what's said once `release` ends it |
| `bar("release")` | ends push to talk; does nothing unless `hold` started it |
| `bar("cancel")` | stops listening and forgets what was heard |
| `bar("agents")` | opens or closes the agents menu, or the agents settings when there's no agent |
| `bar("voice")` | opens Voice for the agent, when it talks back |

For push to talk, `onTap: bar("listen"); onLongPress: bar("hold"); onRelease: bar("release")` on one node: a tap
listens, holding talks until the finger lifts. `set`, `clear`, `release` and `cancel` work anywhere, triggers too; the
rest don't work in a trigger, and `listen`, `hold`, `agents` and `voice` not in `onPress` or `onRelease` either, which
run before the finger lifts. `bar(...)` and `android.bar` work only in a bar file. `bar(...)` doesn't refresh the
file's sources.

`owl-check bar.owl` draws the bar in its frame at the bottom of the screen, empty.
