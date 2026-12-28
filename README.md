# AyXlate — Instant On-Screen Chat Translator

Standalone Android app by **iMAYX** (`ayx.translate`) for instant (~0.1s) offline translation over **any user-selected app** (WhatsApp, WhatsApp Business, Telegram, Instagram, Discord, Messenger, and more).

## Features
- **Any-App Screen Translator:** Choose which installed apps enable the draggable floating glass pill via `AccessibilityService` (`TYPE_ACCESSIBILITY_OVERLAY`). Ignores password fields and never uploads chat history.
- **Offline Neural Models (ML Kit):** 59 downloadable languages with `<10ms` auto language ID, warm 8-client LRU pool (~50–120ms translation), and 600-entry memory cache (0ms repeat hits).
- **Reply Translator:** Type in your language inside the floating overlay and paste the translated text directly into the active chat input box (`ACTION_SET_TEXT` + clipboard fallback).
- **Backend Ad Unlock, Releases & Notifications:** Syncs with `https://api.imayx.in/api/ayxlate/{config,release,notifications}` every 6 hours via `WorkManager`.
- **Material 3 Expressive UI:** WhatsAyX-style kinetic splash screen, Round-40 top frame, monochrome tonal Bento cards, 10 palettes, 8 morphing loading shape sets, and 18 UI languages.
