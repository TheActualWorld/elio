# Elio

A minimal, obsidian-monochrome desktop music player built with **PySide6** and **`libmpv`**.

![Elio Stage Mode](assets/stage.jpg)

## Features

- **3-Pane Workspace & Stage Mode**: Classic library / playlist / lyrics layout alongside a distraction-free Stage view (`Ctrl+L`) with ambient album glow and synced lyrics.
- **Synced & Plain Lyrics**: Reads local `.lrc` sidecar files and falls back to [LRCLIB](https://lrclib.net/) with live timestamp highlighting, click-to-seek, and per-track timing offset (`-0.5s` / `+0.5s`).
- **Online Discover & Offline Downloads**: Search and stream directly or download tagged `.mp3` tracks with embedded artwork via `yt-dlp`.
- **SQLite Library & Playlist Tabs**: Fast metadata/waveform/album-art caching, multi-tab offline & online playlists, plus `.aimppl4` and `.m3u8` import/export.
- **DSP & Equalizer**: Built-in 20-band equalizer with presets, speed/tempo/pitch controls, reverb, echo, chorus, flanger, stereo enhancer, and silence removal (`Ctrl+E`).
- **Live Audio Visualizer**: Real-time PipeWire FFT spectrum analyzer with waveform seekbar.
- **Local HTTP Control API**: Optional lightweight control server on `127.0.0.1:19122` for external widgets and scripts.

![Elio Workspace](assets/main.png)

## Keyboard Shortcuts

| Shortcut | Action |
| :--- | :--- |
| `Space` | Play / Pause |
| `Ctrl+L` | Toggle Stage Mode |
| `Ctrl+K` | Open Online Discover |
| `Ctrl+F` | Filter Current Playlist |
| `Ctrl+E` | Open Equalizer / DSP |
| `Ctrl+J` | Jump to Playing Track |
| `Ctrl+T` | New Playlist |
| `Ctrl+Left` / `Ctrl+Right` | Previous / Next Track |
| `Ctrl+Up` / `Ctrl+Down` | Playback Speed ±0.05x |
| `Ctrl+N` | Reset Speed to 1.00x |
| `Alt+Up` / `Alt+Down` | Reorder Selected Tracks |
| `Delete` | Remove Selected Tracks |

## Requirements

- **Python** 3.11+
- **System packages**: `mpv` (`libmpv`), `ffmpeg` / `ffprobe`
- **Optional**: `yt-dlp` in `PATH` (for online search, streaming, and downloads)

## Installation & Run

```bash
git clone https://github.com/TheActualWorld/elio.git
cd elio
pip install -r requirements.txt
python main.py
```

## License

MIT
