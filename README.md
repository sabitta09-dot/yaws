<div align="center">
  <img src="Assets/yaws-logo.png" alt="YAWS logo" width="160">

  # YAWS

  ### A free, open-source YouTube client for Android — with a liquid-glass look, Trending, Colour Boost / HDR, and AI dubbing.

  **[⬇ Download the latest APK](https://github.com/sabitta09-dot/yaws/releases/latest)**
</div>

---

## What YAWS adds

- **Liquid-glass UI** — frosted, translucent top bar, bottom bar, search / settings / notification buttons, settings cards, watch-page action buttons (Like, Dislike, Save, Share, Download, Subscribe), comments, and the player's settings and quality sheets.
- **Trending** — a Trending chip on Home showing what is trending right now (India by default, follows your content region).
- **Colour Boost and HDR** — two chips next to the quality chip in the player. Colour Boost lifts saturation and contrast; HDR applies a simulated HDR tone curve (and prefers real HDR streams on HDR screens).
- **AI language (dubbing)** — pick a language (Hindi, English, Odia, Bengali, Tamil, Telugu, …) and YAWS reads the video's captions aloud in that language with your phone's best natural voice, while the original background audio keeps playing quietly underneath. Free; an optional "Pro voice" API key can be added in settings.
- **Smoother animations** — spring-based screen transitions and bouncy glass buttons.
- New name and leaf logo everywhere.

## Download

Get `YAWS-arm64-v8a.apk` (most phones) or `YAWS-universal.apk` (any phone) from the
[Releases page](https://github.com/sabitta09-dot/yaws/releases/latest). Every build is signed with the same key, so new versions install over old ones.

Each push to `main` is built by GitHub Actions (`.github/workflows/build.yml`) and published as release `v1.0.<run number>`.

## Build it yourself

```bash
./gradlew :app:assembleFossRelease
```

APKs land in `app/build/outputs/apk/foss/release/`.

## Credits and license

YAWS is a fork of **[Flow](https://github.com/Flow-Tube/Flow)** by A-EDev and the Flow contributors — the YouTube
extraction, player, FlowNeuro recommendation engine ("Flow Android Client") and nearly everything else come from that project.
Thank you!

YAWS, like Flow, is free software released under the **GNU General Public License v3.0** — see [`License`](License).
The full source of every YAWS release is in this repository.

YAWS is not affiliated with YouTube or Google.
