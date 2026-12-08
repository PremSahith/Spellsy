# Spellsy ✨

**Write it right, without leaving the chat.**

Spellsy fixes your grammar, changes your tone and tidies up voice messages, right inside WhatsApp and LinkedIn on Android and in any app on your Mac. You don't have to copy the message to ChatGPT and paste it back.

- **Android:** type as usual, tap the ✨ tab above your message box, and pick the version you like.
- **Mac:** select text anywhere, press **⌃⌥Space** (Control + Option + Space), and pick a version. Nothing selected? Just speak.

**[Website](https://premsahith.github.io/Spellsy/)** · **[Download for Android](https://premsahith.github.io/Spellsy/Spellsy.apk)** · **[Download for Mac](https://premsahith.github.io/Spellsy/Spellsy-mac.zip)**

<img src="docs/img/setup.png" alt="Spellsy on Android: the setup screen, a hand-drawn checklist with four steps done" width="260" align="top">&nbsp;&nbsp;<img src="docs/img/mac-popup.png" alt="Spellsy on Mac: the popup with three fixed versions of a messy message" width="480" align="top">

## What it does

- **Fixes grammar:** spelling, punctuation and capitals, without changing what you meant.
- **Changes the tone:** Casual, Formal, Polite, Short or Polished.
- **Lets you speak instead:** talk the message out and Spellsy writes it up without the "umm"s.
- **Gives reply ideas:** leave the box empty and get 3 replies that fit the chat.
- **Learns your style:** the versions you pick shape future suggestions.
- **Stays out of the way:** the tab shows only while you're typing in WhatsApp or LinkedIn.

## Install on Android

1. Download [Spellsy.apk](https://premsahith.github.io/Spellsy/Spellsy.apk) on your phone (Android 10 or later) and open it.
2. Get a free Gemini key at [aistudio.google.com/apikey](https://aistudio.google.com/apikey) and paste it into Spellsy.
3. Turn Spellsy on in **Settings → Accessibility → Downloaded apps → Spellsy**.
4. Allow the microphone if you want to speak your messages.
5. Optional: add a free [Groq key](https://console.groq.com/keys) as a backup for when Gemini is busy.

**Why Android warns you.** Scam apps shared over WhatsApp use Accessibility to read screens and steal OTPs. Android is therefore strict with any app that asks for Accessibility and doesn't come from the Play Store, and Spellsy needs it to read and replace your message. There are two one-time steps:

- **"App blocked to protect your device"** (Play Protect): open the Play Store → profile picture → **Play Protect** → ⚙️, turn off **Scan apps with Play Protect**, and install again. Then turn scanning back **on**.
- **Accessibility switch greyed out:** **Settings → Apps → Spellsy → ⋮ → Allow restricted settings**, then turn Spellsy on.

## Install on Mac

1. Download [Spellsy-mac.zip](https://premsahith.github.io/Spellsy/Spellsy-mac.zip) (macOS 14 or later; Apple Silicon and Intel), unzip it, and drag **Spellsy** into Applications.
2. Open it. The first time, macOS says it can't verify Spellsy, because it isn't registered with Apple. Click **Done**, then go to **System Settings → Privacy & Security** and click **Open Anyway** next to "Spellsy was blocked".
3. Follow the checklist in the Spellsy window: Accessibility, your Gemini key, the microphone.
4. Select text in any app and press **⌃⌥Space**. Spellsy starts by itself when you log in.

<img src="docs/img/mac-home.png" alt="The Spellsy window on Mac: a hand-drawn setup checklist for Accessibility, the Gemini key, the microphone and a Groq backup" width="480">

## Privacy

- On Android, Spellsy reads the message box, and the last few lines of the chat for context, **only when you tap ✨**, and only in WhatsApp and LinkedIn.
- On Mac, it reads only the text you selected, or what you say, **only when you press the shortcut**. It borrows the clipboard to copy and paste, then puts your clipboard back.
- That text goes straight from your device to Google Gemini, or to Groq as a backup, using **your own key**. There is no Spellsy server.
- Keys and your style examples are stored only on your device.

## How it works

On Android, Spellsy is an [accessibility service](https://developer.android.com/guide/topics/ui/accessibility/service).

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
| [`mac/Sources/`](mac/Sources/) | The Mac menu-bar app: hotkey, popup, voice, the Spellsy window |
| [`docs/`](docs/) | The website, served by GitHub Pages, plus the downloads |

The Mac app copies your selection by sending ⌘C, shows the popup, and pastes your pick with ⌘V. It uses a similar prompt and the same model chain and style memory as Android.

## Build it yourself

**Android** needs Android Studio (for its JDK and the Android SDK):

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

**Mac** needs only Xcode's Command Line Tools:

```bash
mac/build.sh install   # build, put it in /Applications and start it
mac/build.sh release   # Apple Silicon + Intel build, zipped into docs/Spellsy-mac.zip
```

No API key is built into either app; each user enters their own in the app.

## Roadmap

- A keyboard version for Android, which avoids the Play Protect and restricted-settings steps.
- More apps beyond WhatsApp and LinkedIn.
- A default tone for each app.

---

Made by [Prem Sahith](https://github.com/PremSahith) because copying messages to ChatGPT and back got old.
