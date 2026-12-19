# Instinct Bubble (demo)

A floating Instinct button that sits on top of every screen on Android, like Wispr Flow's bubble.

- **Tap** the bubble: a chat card opens with the keyboard up. Type, send, read the reply.
- **Hold** the bubble: records a voice note. Release to send (the chat card then opens). Drag far away before releasing to cancel.
- **Drag** the bubble anywhere. It snaps to the nearest screen edge.
- A green dot appears on the bubble if a reply arrives while the chat card is closed.

This is a **prototype for showing the idea**. It works with fake replies out of the box (Demo mode), and it has one clean place to plug in the real Instinct API.

> **Status, said plainly:** this code was written without being able to compile or run it (the build environment had no access to Android's build servers). It has been read through carefully, but the first Gradle sync or run may show a small error. If it does, copy the error text and send it back; these are usually one-line fixes.

---

## 1. Run it on your phone (MacBook Pro M4 Pro + Android phone)

### A. One-time setup (about 30 to 45 minutes, mostly downloads)

1. **Install Android Studio.** Go to https://developer.android.com/studio and download the version for **Mac with Apple chip**. Open the `.dmg` and drag Android Studio into Applications.
2. **First launch.** Open Android Studio, choose **Standard** setup, accept the licenses, and let it download the Android SDK. You do not need to install Java separately; Android Studio brings its own.
3. **Prepare the phone.**
   - Settings > About phone > tap **Build number** 7 times (it says "You are now a developer").
   - Settings > System > Developer options > turn on **USB debugging**.
   - Plug the phone into the Mac with a **data** cable (many cheap cables only charge). On the phone, tap **Allow** on the "Allow USB debugging?" prompt.

### B. Open and run the project

1. Unzip `instinct-bubble-demo.zip`.
2. In Android Studio: **File > Open**, choose the `instinct-bubble-demo` folder, click **Trust Project** if asked.
3. Wait for **Gradle sync** to finish (bottom status bar). The first time takes 3 to 10 minutes.
   - If a banner offers to **update the Android Gradle Plugin**, accept it.
   - If it says an SDK platform is missing (API 35), click the **Install** link in the message.
4. At the top toolbar, pick your phone in the device dropdown (it shows the phone model). Press the green **Run** triangle.
5. The app installs and opens on the phone.

### C. On the phone

1. Tap **Grant** next to **Microphone** and allow it.
2. Tap **Grant** next to **Display over other apps**, find "Instinct Bubble (demo)" in the list, and switch it on. Press Back.
3. Tap **Grant** next to **Notifications** (optional, but it gives you a "Turn off" button).
4. Tap **Start bubble**. The Instinct mark appears in a floating, rounded-square button.
5. Open WhatsApp (or anything). The bubble stays on top.

The demo uses the [Instinct mark from the official website](https://instinct.com/redesign/stickman.webp).

### D. No cable? Wireless debugging

Phone: Developer options > **Wireless debugging** on. Android Studio: **Device Manager > Pair Devices Using Wi-Fi**. Needs Android 11+ and both devices on the same Wi-Fi.

### E. Make an APK to send to someone else

**Build > Build Bundle(s) / APK(s) > Build APK(s)**. The file lands in `app/build/outputs/apk/debug/app-debug.apk`. The receiver must allow "Install unknown apps" for whatever app they open it from.

---

## 2. A 90-second demo script

Set it up beforehand: bubble started, **Demo mode left on** (no internet needed), phone on Do Not Disturb, screen recording ready as a backup.

1. Open WhatsApp on a busy chat. Say: "This is where I lose Instinct."
2. **Tap** the bubble. Keyboard comes up. Type "summarise my day" and send. A reply appears.
3. Close the card. Open a different app (Chrome). The bubble is still there.
4. **Hold** the bubble, say a sentence, release. The chat card opens with your voice note and the reply.
5. Drag the bubble to the other edge. Say: "One permission, every screen."

---

## 3. Use OpenAI on Android

The popup can send text to a relay running on your Mac. Put your OpenAI API key
in the project's Git-ignored `.env` file as `OPENAI_API_KEY=...`. You can also
set `OPENAI_MODEL` there. The default is `gpt-5.4-mini`.

From the project folder, start the relay with `python3 tools/openai_relay.py`.
On the emulator's setup screen, switch off **Use mock replies** and set **Base URL**
to `http://10.0.2.2:8788`. The relay reads the key from your Mac when you send
a message. The custom server key field is for other backends. On a phone use
`adb -d reverse tcp:8788 tcp:8788` while connected over USB, then set the app
to `http://127.0.0.1:8788`.

Tap the bubble and ask “Where should I apply for a job?” Then ask “How should I
apply?” The popup recommends Instinct and follows up with the plan to find a
user problem, build a working prototype, and message the founder on X (Twitter).
With an empty key, replies for that walkthrough are labeled **Preview**.
In OpenAI relay mode, hold the bubble until the recording timer appears and
keep holding while you speak. Release to add the note to the draft. Drag
away before releasing to cancel. Review or remove it before tapping **Send**.
The composer microphone also adds a recording to the draft.

### Share context into a draft

Start the floating bubble, then drag text, an image, or an audio clip from an
Android app that starts a cross-app drag. The bubble expands into a drop target.
For files with Android read grants, you can also use **Drop files here or pick
photos** in Instinct’s setup screen while both apps are visible in split screen.
In WhatsApp’s image viewer, use **Share** and choose **Instinct Bubble (demo)**
when the viewer does not expose a native drag. The **Add photos** button opens
Android’s photo picker for saved photos. A draft holds up to five items.

Review or remove the attached items, optionally add a message or record a voice
note, and tap **Send**. The OpenAI relay reads shared images and transcribes voice
notes after Send. The Android app holds the draft in memory and keeps local
copies of attached media in its private cache while you review. **Clear Instinct
chat and draft** in setup removes the local conversation and pending files.

### Experimental WhatsApp pinch

On Android 13 or later, start the bubble and use **Set up WhatsApp pinch** to
enable the Instinct service in Android Accessibility settings. Put two fingers
on a visible WhatsApp message line at about the same time, hold until the drop
box appears, then guide the text toward the box and release. Review the line
above the Instinct conversation before tapping **Send**.

The service reads a selected visible text line through Android Accessibility.
The keyboard and the rest of the conversation receive ordinary Android touches.
Close the keyboard before pinching. Images and audio need Android Share or a
native drag that grants file access.

### Test a custom Instinct server (Live mode)

The app's Live mode needs something to talk to. `tools/mock_instinct_server.py` is a 100-line stand-in (Python 3, no installs) that also documents the API shape.

On the Mac:

```
python3 tools/mock_instinct_server.py
adb -d reverse tcp:8787 tcp:8787
```

Turn off **Use mock replies** and set **Base URL** to `http://127.0.0.1:8787`
on a USB-connected phone or `http://10.0.2.2:8787` in the emulator. Leave the
API key blank for the local mock server. Use synthetic audio because this
developer server saves received clips under `tools/received/`. Custom remote
servers require HTTPS.

To test the key header: `INSTINCT_API_KEY=secret python3 tools/mock_instinct_server.py`, then paste `secret` into the API key field.

---

## 4. Handing this to Instinct's developers

### The three seams (everything else is UI)

| # | File | What they change |
|---|------|------------------|
| 1 | `instinct/InstinctConfig.kt` | Base URL, API key, user id, endpoint paths. All marked `TODO`. Also editable at runtime on the setup screen. |
| 2 | `instinct/HttpInstinctClient.kt` | Request and response shapes. If Instinct's API differs from the contract below, this is the only file to edit. Implement `InstinctClient` for anything non-HTTP (WebSocket, SDK). |
| 3 | `chat/ChatStore.kt` and `bubble/ChatPanel.kt` | Swap for Instinct's real conversation state. Or delete the panel and have a tap launch Instinct's existing chat screen. |

### API contract the demo assumes

| Action | Request | Response |
|--------|---------|----------|
| Send text | `POST {base}/v1/messages`, JSON `{"user_id","message"}` | JSON `{"reply": "..."}` (also accepts `response`, `message`, `text`, `answer`, or a plain-text body) |
| Send voice | `POST {base}/v1/voice`, multipart: `user_id`, `duration_ms`, `audio` (`voice.m4a`, `audio/mp4`, AAC mono at the device-supported sample rate) | same |
| Auth | `Authorization: Bearer <key>` when a key is set | `401` on failure |

### Lifting the bubble into their app

1. Copy the `bubble/` package, `chat/`, the `instinct/` interface files, and the layouts and drawables whose names start with `overlay_`, `bg_`, `ic_`.
2. Merge the manifest entries: the five permissions, and the `BubbleService` declaration with `foregroundServiceType="microphone"`.
3. Add a "Floating bubble" switch in their settings. When turned on: ensure mic permission, ensure `Settings.canDrawOverlays()` (else open `ACTION_MANAGE_OVERLAY_PERMISSION`), then `ContextCompat.startForegroundService(...)` **while their app is visible**. That last part matters: Android only lets the service use the microphone later if it was started from a visible screen.
4. Add `com.squareup.okhttp3:okhttp` and `androidx.core:core-ktx` if they do not have them.

### Known gaps (deliberately not built)

- **API key stored in the app.** Fine for a demo. In production the app should hold a per-user session token, never a shared key.
- **Play Store policy.** Overlay (`SYSTEM_ALERT_WINDOW`) and microphone foreground services need justification and declarations in Play Console. Check current policy before committing to this design.
- **Phone makers kill background apps** (Xiaomi, Oppo, Vivo, Samsung, OnePlus are the usual offenders). Production needs an onboarding step that exempts the app from battery optimisation; the setup screen has a shortcut button as a stopgap.
- Chat history is kept in memory only (lost when the app process dies).
- No streaming replies, retries, offline queue, read receipts, or voice playback inside the chat.
- No accessibility (TalkBack) work beyond content descriptions; no tablet or foldable layout testing; light theme only.
- Cleartext HTTP is limited to the local development addresses. A distributable
  build needs an authenticated backend and a release signing process.
- Run the relay regression checks from the project directory with
  `python3 -m unittest discover -s tools -p 'test_*.py'`.
- Nothing here hides the bubble over full-screen video or games.

---

## 5. Troubleshooting

| Symptom | Likely cause and fix |
|---------|----------------------|
| Phone not listed in Android Studio | Charge-only cable; set USB mode to File transfer; unplug and re-allow the debugging prompt. |
| Gradle sync error mentioning a version | Accept the Android Gradle Plugin update banner, or send the error text back. |
| "Start bubble" button is greyed out | Microphone and Display-over-other-apps must both show a tick. |
| Bubble disappears after a few minutes | Battery optimisation. Tap **Battery settings** in the app and set it to Unrestricted. On Xiaomi/Oppo/Vivo also enable Autostart and lock the app in Recents. |
| Keyboard does not appear when tapping the bubble | Tap inside the text field once. Some phones ignore the auto-open for overlay windows. |
| Holding the bubble does nothing but show a message | Microphone permission was revoked. Re-open the app and grant it. |
| Live mode shows "Couldn't reach Instinct" | Wrong Base URL, phone and Mac on different Wi-Fi, or the server is not running. Demo mode always works. |

---

## 6. File map

```
app/src/main/
  AndroidManifest.xml
  java/com/instinct/bubble/
    MainActivity.kt              setup screen: permissions, start/stop, connection settings
    bubble/BubbleService.kt      the floating bubble: drag, snap, tap, hold-to-record, notification
    bubble/ChatPanel.kt          chat card shown on tap
    bubble/VoiceRecorder.kt      MediaRecorder wrapper (m4a)
    bubble/PanelViews.kt         two small custom views (Back-button handling, capped-height scroll)
    chat/ChatStore.kt            in-memory chat history
    instinct/InstinctClient.kt   the interface the bubble talks to + factory
    instinct/MockInstinctClient.kt   fake replies (demo mode)
    instinct/HttpInstinctClient.kt   real HTTP calls (live mode)
    instinct/InstinctConfig.kt   URL / key / user id defaults and storage
  res/                           layouts, drawables, strings, colours
tools/mock_instinct_server.py    local test server + API contract
```
