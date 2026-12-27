<div align="center">

<img width="200" height="200" src="./app/src/main/res/drawable/chimahon.png" alt="Chimahon icon" />
<h1 align="center">Chimahon</h1>

**Immersion-focused Mihon fork with Manga, Novel, and Anime support.**

[![GitHub downloads](https://img.shields.io/github/downloads/Chimahon/chimahon/latest/total?label=Latest%20Downloads&labelColor=27303D&color=0D1111&logo=github&logoColor=FFFFFF&style=flat)](https://github.com/Chimahon/chimahon/releases/latest)
[![GitHub downloads](https://img.shields.io/github/downloads/Chimahon/chimahon/total?label=Total%20Downloads&labelColor=27303D&color=0D1111&logo=github&logoColor=FFFFFF&style=flat)](https://github.com/Chimahon/chimahon/releases)
[![Discord](https://img.shields.io/badge/Discord-5865F2?logo=discord&logoColor=white&label=)](https://discord.gg/Ak2sW9Nvr9)

---

Chimahon is a specialized Android reader designed for language learners and immersion enthusiasts. It extends the powerful core of **Mihon/Komikku** with integrated tools for dictionary lookup, OCR-assisted text capture, and seamless flashcard creation for vocabulary mining.

## 🖼️ Screenshots

<p align="center">
  <img src="./.github/readme-images/novel.png" width="32%" />
  <img src="./.github/readme-images/popup-manga.png" width="32%" />
  <img src="./.github/readme-images/dict-tab.png" width="32%" />
  <img src="./.github/readme-images/anime.jpg" width="64%" />
</p>

## 🚀 Key Immersion Features

### 📖 Novel & Manga Support
- **Novel Reader**: E-book reader with inline dictionary lookup and an illustration viewer for art OCR and vocabulary mining, plus EPUB/LNRReader extension support and OPDS catalogs.
- **Manga Reader**: Native reading experience with support for all major online and local sources, including local PDFs and OPDS.
- **Panel-by-Panel Navigation**: AI-driven comic panel detection and smart panel-by-panel reading navigation powered by LiteRT.
- **On-Device OCR**: High-performance text recognition with the Chrome AI and Paddle engines — no internet connection required, with model management in OCR settings and bulk OCR for whole chapters.
- **.mokuro Support**: Native integration for reading `.mokuro` formatted manga files with pre-rendered OCR overlays.

### 🔍 Native Dictionary Lookup
- **Dictionary Tab**: Import and manage multiple dictionary files directly in-app.
- **Multi-Language Support**: Full support for Japanese, Chinese, Korean, and more.
- **Recursive Lookups**: Effortlessly search within definitions to clarify complex terms.
- **Slick Dictionary Popup**: A modern, customizable lookup interface with support for custom fonts, themes, and recursive searches.
- **E-Ink Optimized**: High-contrast mode designed specifically for e-paper devices.
- **Pitch Accent**: Native support for visualizing Japanese pitch accent patterns.
- **Native Dictionary Renderer**: Lightweight native rendering for fast dictionary lookups, with full support for custom CSS styling.

### 🎴 Anki Integration
- **Direct Mining**: Create Anki cards instantly from lookup results while reading.
- **Screenshot Crop**: Manually crop images for your cards with specialized UI.
- **Smart Markers**: Flexible field mapping for expression, reading, glossary, pitch, and context sentences, including monolingual/bilingual definition markers, dictionary categories, selected-glossary markers, cover images, and word/sentence audio.
- **Lapis Preset**: Bundled [Lapis](https://github.com/donkuri/lapis) notetype preset — the model is created in AnkiDroid automatically if missing.
- **Alternative Anki Apps**: Compatible with AnkiDroid and the kuma3 fork.
- **Duplicate Checking**: Reliable duplicate detection to prevent redundant flashcards.

### 🌐 Screen OCR Lookup
- **Any App**: Look up and mine text from any app — capture your screen, tap any word, and get an instant dictionary definition.
- **Camera OCR**: Point the camera at text for instant lookups, and launch screen lookup from a Quick Settings tile.

### 🎬 Anime & Video Player
- **Video Player**: Full MPV player with subtitle lookup and frame-accurate OCR for vocabulary mining.
- **Jimaku Support**: Seamless integration for searching, fetching, and syncing Japanese subtitles.
- **Video Frame OCR**: Look up any on-screen text, signs, or hardsubs directly from the video, even if it's not present in the subtitle file.
- **Built-in YouTube Extension**: Stream and mine content directly from YouTube inside the app.
- **Anime Library**: Browse, track, and organize your anime with source extensions and external tracker sync, including seasons, feed, migration, and Jellyfin.
- **Downloads & Presence**: Parallel downloads, external downloaders (YTDLnis/Seal), downloaded-subtitle folders, and Discord Rich Presence for anime and novels.

---

## 🛠️ Core Features (Inherited from Upstream)

Chimahon retains all the features of **Komikku** and **Mihon**:

<p align="center">
  <img src="./.github/readme-images/screens.png" alt="komikku Screenshots" width="100%"/>
</p>

- **Massive Source Support**: Access thousands of manga via community-made extensions.
- **Suggestions**: Discover related titles directly within the app.
- **Auto-Theme**: UI colors that adapt to the cover art of what you're reading.
- **Cloud Sync**: 2-way progress tracking with MyAnimeList, AniList, Kitsu, and more.
- **Privacy & Backups**: Hidden categories and secure backups (Local or Cloud).
- **Customization**: Extensive theme options, color palettes, and reader settings.

---

## 📥 Download

[![Stable Release](https://img.shields.io/github/v/release/Chimahon/chimahon.svg?maxAge=3600&label=Download%20Stable&labelColor=06599d&color=043b69)](https://github.com/Chimahon/chimahon/releases/latest)

*Requires Android 8.0 or higher.*

### Verifying releases

Every Chimahon APK on GitHub Releases is signed with the same release key. You can verify a download by comparing its signing certificate fingerprint with the one below:

- **Signer:** `CN=Chimahon, OU=Chimahon, O=Chimahon, L=Unknown, ST=Unknown, C=US`
- **SHA-256:** `70:04:5E:5A:CB:36:D3:1C:56:FF:FB:A8:92:74:23:08:71:0C:7A:1C:83:65:6E:47:D5:1A:36:D4:E6:92:4D:73`

With the Android SDK build tools installed:

```bash
apksigner verify --print-certs chimahon-vX.Y.Z.apk
# Signer #1 certificate SHA-256 digest: 70045e5acb36d31c56fffba892742308710c7a1c83656e47d51a36d4e6924d73
```

The SHA-256 digest printed by `apksigner` must match the fingerprint above (ignoring `:` separators and case). Only install Chimahon APKs whose signer matches — Android also enforces this key for in-place updates, so a differently-signed APK cannot update an existing installation.

---

## 🤝 Contributing & Support

- **Bugs/Requests**: Please check the [Changelog](./CHANGELOG.md) and open an [Issue](https://github.com/Chimahon/chimahon/issues).
- **Discord**: Join our community for help and discussion: [Join Discord](https://discord.gg/Ak2sW9Nvr9)
- **Contributing**: Pull requests are welcome! See [CONTRIBUTING.md](./CONTRIBUTING.md) for details.
- **Sponsor**: Support development on [GitHub Sponsors](https://github.com/sponsors/sohilsayed).

After cloning, pull the submodules recursively before building:

```bash
git submodule update --init --recursive
```

### See also

- [Mangatan](https://github.com/1Selxo/Mangatan) by selxo: Alternative for other platforms with the ability to sync with Chimahon.

### Credits & Acknowledgments

- [Yomitan](https://github.com/yomidevs/yomitan): Inspiration for language-processing workflows.
- [owocr](https://github.com/AuroraWright/owocr): Base for OCR merge and reconstruction logic.
- [hoshidicts](https://github.com/Manhhao/hoshidicts/): Native dictionary engine powering our lookups.
- [manga-panel-detector-yolo26n](https://huggingface.co/leoxs22/manga-panel-detector-yolo26n) by [@leoxs22](https://huggingface.co/leoxs22): YOLO model powering panel-by-panel navigation and speech bubble detection.
- [Machita Chima (町田ちま)](https://www.youtube.com/channel/UCo7TRj3cS-f_1D9ZDmuTsjw): App name inspiration.

### License

This project is licensed under the **GNU General Public License v3.0**. See [LICENSE](./LICENSE) for details.

---

<div align="center">
  <p>Made with ❤️ for the immersion community.</p>
  <a href="https://github.com/sohilsayed/chimahon/graphs/contributors">
    <img src="https://contrib.rocks/image?repo=sohilsayed/chimahon" alt="Chimahon contributors" width="600"/>
  </a>
</div>
