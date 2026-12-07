# Changelog — Hikari (ZEROeRR1 Fork)

All notable changes in this fork (**[ZEROeRR1/hikari](https://github.com/ZEROeRR1/hikari)**) are documented here.

> **Upstream Base:** Based on **[Hikari](https://github.com/codegeasse1/hikari)** (`v0.12.162`) by [codegeasse1](https://github.com/codegeasse1).

---
## 1.2.1-fork

### changes
- **just one minor change**
## 1.2.0-fork

### Added & changed
- **Refined and consistent player ui**
- **Added support for episodes download with external downloader**
- **Fixed scrolling to the very bottom (everywhere now)**
- **Others**
  
## 1.1.5-fork
### Added
- **Beautiful Player UI arrives**

## 1.1.4-fork

### Added
- **Smooth streaming** — significantly improved streaming for better experience.
- **Multithreaded Downloads** — parallel multi-connection downloading in the built-in downloader.
- **Better External Downloader Support** — direct integration for **1DM+**, **ADM**, and other external download managers with pre-filled filenames.
- **Smart External Handoff** — adaptive header probe before launching external managers to prevent CDN `429 Too Many Requests` and `403 Forbidden` errors.
- **Default Collection Launch** — open any collection automatically by default without needing to click its tile.
- **Direct Collection Switching** — jump directly into any other collection while browsing or searching without clicking tiles.
- **Launch Update Check Toggle** — option under *Settings → About & Updates* to disable automatic update checks on startup.
- **Streaming Services Toggle** — option to turn off streaming services.
- **Auto-Hide Keyboard** — automatically dismisses the keyboard on scroll or outside tap.

### Changed
- **Disabled Continuous Logging** — reduced background logging overhead.
- **Native Overscroll** — replaced the custom wobble scroll animation with native Android stretch overscroll.
- **Fork Links & CI** — updated in-app GitHub/Telegram links to this fork and configured automated continuous APK builds.

---

## Upstream History

For the full history of the original Hikari project (`v0.3.68` – `v0.12.162`), see the [upstream CHANGELOG.md](https://github.com/codegeasse1/hikari/blob/main/CHANGELOG.md).
