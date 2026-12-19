# Elio

Minimal obsidian monochrome desktop music player built with PySide6 and `libmpv`.

## Features

- Local library scanning with SQLite metadata & album art caching
- Multi-playlist tabs (`.aimppl4` / `.m3u8` import and export)
- Online music search, streaming, and offline download via `yt-dlp`
- Synced `.lrc` and LRCLIB lyrics with stage view mode (`Ctrl+L`)
- Built-in DSP / equalizer / sound effects dialog and live PipeWire FFT visualizer
- Optional local HTTP control API on `127.0.0.1:19122`

## Requirements

- Python 3.11+
- `libmpv` (`mpv`) and `ffmpeg` / `ffprobe` installed on your system
- `yt-dlp` in `PATH` (for online search/streaming/downloads)

## Run

```bash
pip install -r requirements.txt
python main.py
```
