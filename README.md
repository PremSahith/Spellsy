# Spellsy ✨

**Write it right, without leaving the chat.**

Spellsy fixes your grammar, changes your tone and tidies up voice messages right inside WhatsApp and LinkedIn on Android. You don't have to copy the message to ChatGPT and paste it back. Type as usual, tap the ✨ tab above your message box, and pick the version you like.

**[Website](https://premsahith.github.io/Spellsy/)** · **[Download for Android](https://premsahith.github.io/Spellsy/Spellsy.apk)**

<img src="docs/img/setup.png" alt="Spellsy setup screen: a hand-drawn checklist with four steps done" width="300">

## What it does

- **Fixes grammar:** spelling, punctuation and capitals, without changing what you meant.
- **Changes the tone:** Casual, Formal, Polite, Short or Polished.
- **Lets you speak instead:** talk the message out and Spellsy writes it up without the "umm"s.
- **Gives reply ideas:** leave the box empty and get 3 replies that fit the chat.
- **Learns your style:** the versions you pick shape future suggestions.
- **Stays out of the way:** the tab shows only while you're typing in WhatsApp or LinkedIn.

## Install

1. Download [Spellsy.apk](https://premsahith.github.io/Spellsy/Spellsy.apk) on your phone (Android 10 or later) and open it.
2. Get a free Gemini key at [aistudio.google.com/apikey](https://aistudio.google.com/apikey) and paste it into Spellsy.
3. Turn Spellsy on in **Settings → Accessibility → Downloaded apps → Spellsy**.
   If the switch is greyed out, go to **Settings → Apps → Spellsy → ⋮ → Allow restricted settings** first.
4. Allow the microphone if you want to speak your messages.
5. Optional: add a free [Groq key](https://console.groq.com/keys) as a backup for when Gemini is busy.

## Privacy

- Spellsy reads the message box, and the last few lines of the chat for context, **only when you tap ✨**, and only in WhatsApp and LinkedIn.
- That text goes straight from your phone to Google Gemini, or to Groq as a backup, using **your own key**. There is no Spellsy server.
- Keys and your style examples are stored only on your phone and are excluded from backups.

## How it works

Spellsy is an Android [accessibility service](https://developer.android.com/guide/topics/ui/accessibility/service).

- It shows a small floating tab above the focused message box.
- It reads the box and the visible chat when you tap the tab.
- It asks the model for 3 versions as JSON.
- It writes the version you tap back into the box with `ACTION_SET_TEXT`, or through the clipboard if that fails.

Models are tried in order: Gemini Flash-Lite models first, then Groq's `gpt-oss-120b`, so a busy or rate-limited model doesn't stop you.

| File | What it does |
| --- | --- |
| [`SpellService.kt`](app/src/main/java/com/spellc/SpellService.kt) | Accessibility service: the floating tab, reading and replacing text, voice input |
| [`SuggestionCard.kt`](app/src/main/java/com/spellc/SuggestionCard.kt) | The suggestion card, themed to match WhatsApp or LinkedIn |
| [`Gemini.kt`](app/src/main/java/com/spellc/Gemini.kt) | Prompt, model fallback chain, key and style storage |
| [`MainActivity.kt`](app/src/main/java/com/spellc/MainActivity.kt) + [`Sketch.kt`](app/src/main/java/com/spellc/Sketch.kt) | The hand-drawn setup screen |
| [`docs/`](docs/) | The website, served by GitHub Pages |

## Build it yourself

You need Android Studio (for its JDK and the Android SDK).

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No API key is built into the app; each user enters their own in the app.

## Roadmap

- Mac app: select text anywhere, press a hotkey, get the fixed version.
- More apps beyond WhatsApp and LinkedIn.
- A default tone for each app.

---

Made by [Prem Sahith](https://github.com/PremSahith) because copying messages to ChatGPT and back got old.
