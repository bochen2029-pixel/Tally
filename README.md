# Tally for Android

**Write to an AI today, pick up the conversation tomorrow, and see which earlier letters came back.** Tally keeps each correspondence in SQLite on your Android phone. You choose the voice, decide what stays in context and can look at the exact text before you send it.

**[Download the signed APK](https://github.com/bochen2029-pixel/Tally/releases/download/v0.5.1/Tally-0.5.1.apk)** · **[APK and guide in one ZIP](https://github.com/bochen2029-pixel/Tally/releases/download/v0.5.1/Tally-0.5.1.zip)** · **[Read the phone guide](docs/Tally-Phone-Guide.pdf)** · [Release notes and checksums](https://github.com/bochen2029-pixel/Tally/releases/tag/v0.5.1)

Android 8 or newer · Version 0.5.1 · MIT-licensed source

| A voice of your own | A remembered detail | Room for quiet |
| :---: | :---: | :---: |
| ![First launch with the illustrated lake and an editable prompt](docs/screenshots/welcome.png) | ![Tally recalls a conversation about winter in a lantern garden](docs/screenshots/letters.png) | ![A short wait with Cancel return and Answer now controls](docs/screenshots/pause.png) |

<details>
<summary>See the lake, memory controls and silent meeting prompter</summary>

| A letter’s postmark | Choose what comes back | A cue in a meeting |
| :---: | :---: | :---: |
| ![The lake at the hour a letter was written](docs/screenshots/postmark.png) | ![Memory with a searchable list of earlier exchanges](docs/screenshots/memory.png) | ![Meeting view with a suggested follow-up question and live captions](docs/screenshots/meeting.png) |

</details>

*Screenshots from the Android emulator use fictional conversations and simulated provider replies.*

## Start on your phone

1. Download **Tally-0.5.1.apk** or extract it from **Tally-0.5.1.zip**. GitHub’s automatic source archives are for building the app. Existing users can install the signed update over the previous release to keep their letters.
2. Open the APK in Downloads. If Android asks, allow installation from that source and turn the permission off again afterward.
3. Bring your own [Refuseless API key](https://docs.refuseless.com/quickstart) for chat. Each person should use their own account. Your phone sends selected context directly to the provider and its [usage charges](https://refuseless.com/pricing) apply. You don’t need a VM, VPN or personal server.

Deepgram adds dictation and spoken replies. TypeSafe JEV can check selected decisions. Both are optional and use separate credentials. You can build and test the app without any keys.

**New in 0.5.1** · Even a single “hi” has a receipt. One check means saved on your phone. Two green checks and **Read** mean a reply started or the model chose a pause or quiet ending. Auto passes simple greetings through unchanged.

Prefer fewer dashes? Turn on **Settings → Reply style → Remove em dashes**, then tap **Save reply style**. This local setting changes how this profile’s replies appear in chat and sound in speech. It works on earlier replies too. Your own messages, original tape and prompt stay unchanged. See pages 2 and 8 of the [phone guide](docs/Tally-Phone-Guide.pdf).

## Try a conversation

1. Launch Tally, paste your key and keep the [default personality](app/src/main/assets/tally.txt) or edit it. Tap **Begin**.
2. Try “I'm opening a bookshop that only opens after dark. Nothing too cute.” Then change one detail. “Put it inside a railway station. What changes?”
3. Open **Settings → View context** to see which words will go with a draft. Tap the mark above a reply to see the illustrated lake in the light of the hour it was written.
4. Choose **Library → New correspondence** for a fresh identity. Each profile has its own history, prompt revisions, drafts, meetings and agenda. The provider keys are shared by all profiles in that installation.

### Reply style

Under **Settings → Reply style**, choose **Auto**, **Brief**, **Detailed** or **Original**. Auto uses local text cues to decide when a reply should be brief, explore a question or leave space for the writer. For example, “just listen” can invite a quiet acknowledgment. Original leaves length up to the saved prompt and the conversation.

The optional TypeSafe JEV reply review starts off. **Observe** checks a finished answer without holding up delivery. **Review first** waits for a draft and may make one additional paid model call when a specific recommendation meets your threshold. Delays, a missing key and unavailable review service have fallbacks. For ordinary streaming with no reply review, keep review off. Style cues leave the system prompt and saved user letters unchanged.

### A pause between texts

Choose a timing under **Settings → Reply style → Give me a moment**. Immediate sends as usual. Short pause gives you four seconds to add another part, or eight after a phrase like “one more thing…”. Manual waits for an explicit send. Tap **+** to add each part, the pencil to edit them together or **Send now** to finish. **Send all** includes your unfinished draft.

Typing or leaving chat pauses the countdown. The phone holds parts locally for the current profile. The parts share one receipt. The provider receives one message with blank lines between parts. Photos and hands-free turns keep their usual timing.

### Room for quiet

Under **Settings → Reply style**, enable **Let Tally choose** for a profile. This is off by default. After you send an eligible text, a separate timing request can choose an immediate reply, a 15–60 second wait, or silence. A standalone “No reply needed” is handled locally. Direct questions generally skip the decision. **Answer now** overrides a pause. Start typing to stop a pending return or tap **Cancel return**. Silence leaves the composer open. Photos and hands-free turns are unaffected.

A deferred answer uses Android WorkManager and can arrive in writing while the app is closed. The job can run late. A new turn supersedes the old one, and the scheduled and manual paths compete for a single SQLite claim. The latest two unanswered texts may accompany your next message, without fabricated assistant speech.

### Memory

Open **Library → Memory** to inspect complete exchanges. Long memory is optional. With it enabled, Tally can retrieve up to two matching older exchanges in their original speaking roles. It picks the words locally and sends them as part of the conversation. Tap **Recalled** above a reply to inspect the source.

To see recall at work, select **Last 4**, mention a lantern garden, exchange four short replies about other topics, and ask about the lantern garden again. A match depends on the words used. Switch back to **Full** for the usual recent history budget of 256,000 bytes.

- **Keep** gives a relevant exchange more weight.
- **Unfinished** flags a topic for later. With **Write first** enabled, you can schedule a return to an eligible letter.
- **Close** takes the pair out of long recall. Recent conversation can still contain it.
- **Exclude from context** leaves the original on the phone and omits that pair from future model context. Earlier requests and quotations in other letters remain.

## What leaves the phone

| Feature | What it uses |
| --- | --- |
| Text and photos | [Refuseless](https://refuseless.com/pricing) receives the prompt, selected messages, any temporary guidance and the current photo. The model ID is `deepseek-v4.1-flash-abliterated-fast`. |
| Dictation and audio replies | [Deepgram](https://developers.deepgram.com/) receives audio for Nova-3 transcription and text for Aura-2 Thalia speech. |
| Optional checks | [TypeSafe JEV](https://docs.typesafe.ai/) receives inputs for the checks you enable. These can include transcripts, draft replies and relevant excerpts. Image lookup requires selecting a photo and requesting a search. |
| Local recording | **Meetings → MP3** saves a private recording on the device. Captions send room audio to Deepgram. Prompter adds a brief and selected transcript passages for Refuseless, with optional text checks by JEV. |
| Agenda | Ordinary to-dos and dated reminders are local. **Write first** permits additional paid planning and check-in requests. Android may delay scheduled work. |
| Turn taking | Opt-in paid timing calls send the message, prompt excerpt and up to two recent exchanges to Refuseless. An optional JEV check on a proposed pause sends the current and recent text to TypeSafe. A delayed reply can use a paid call in the background. |

Hands-free listening starts when you enable it. “Hey Tally” and “Hi Tally” are detected locally. After a match, a short audio lead-in and your next utterance go to Deepgram. **Conversation mode** also streams during spoken replies and briefly afterward to let you interrupt. False wakes, echo and nearby voices can all affect the result. Get permission before recording people or sharing room audio.

The app encrypts provider keys with Android Keystore. Other history, recording and photo files use app-private storage. There is no cloud backup of that local record. Uninstalling the app or clearing storage removes it. Export recordings you want to keep.

Go to **Settings → Circuit breakers** to turn individual features off. Long-press the app icon and choose **Text only** for a fallback that keeps your saved prompt, key and letters.

## Build from source

Use JDK 21, Android SDK Platform 37, Python 3.10 or later and the supplied Gradle 9.4.1 wrapper. Configure `ANDROID_HOME` or have Android Studio create `local.properties`. Set `JAVA_HOME` to your JDK if needed.

From the repository root, run the following in PowerShell.

```powershell
python -I tools/bootstrap.py
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

On macOS or Linux, use these commands.

```sh
python3 -I tools/bootstrap.py
sh gradlew :app:testDebugUnitTest :app:assembleDebug
```

The [bootstrap script](tools/bootstrap.py) downloads two libraries and the English keyword model directly from GitHub releases and Maven Central. It verifies SHA-256 hashes before writing each file and never overwrites a different file. Run `python -I tools/bootstrap.py --check` to verify a prepared checkout offline. Gradle needs its own dependency downloads on a fresh machine.

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. The package is `org.wholemachine.tally.dev`. For release builds use Android Studio’s signing wizard or `:app:assembleRelease` and your own signing setup. The release package is `org.wholemachine.tally`. Retain your signing key to install future updates over an existing installation.

### Optional emulator tests

The Android instrumentation runner supplies synthetic microphone audio and simulated network responses. The fixture tests exercise the UI, session isolation, persistence, microphone control, streaming, interruptions, scheduled items and recording recovery. They do not establish live model quality or performance on a real speakerphone.

Audio samples are generated locally. Run the [audio fixture generator](tools/audio-fixtures.ps1) in Windows PowerShell with an installed US English desktop voice. The script prefers Microsoft Zira and can also use Microsoft David. The wake detection tests are sensitive to voice differences. Neither the app build nor the JVM tests need these files.

Use a clean disposable emulator. Replace `emulator-5586` with its serial from `adb devices`.

```powershell
powershell.exe -NoProfile -File tools/audio-fixtures.ps1
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5586 install -t -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5586 install -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5586 shell pm grant org.wholemachine.tally.dev android.permission.POST_NOTIFICATIONS
adb -s emulator-5586 shell pm grant org.wholemachine.tally.dev android.permission.RECORD_AUDIO
adb -s emulator-5586 shell am instrument -w org.wholemachine.tally.dev.test/org.wholemachine.tally.TallyRunner
```

Check the final instrumentation summary for failures. A test device can contain generated transcripts and screenshots even after tests finish.

## Source map

The [app sources](app/src/main/java/org/wholemachine/tally) are Kotlin and Jetpack Compose with a Java MP3 encoder wrapper.

- `Tape`, `Exchange`, `Memory` and `HistoryLane` keep the append-only conversation, hash chain, per-profile settings and recall index. A background worker prepares the index while new turns accumulate. The next request can use the prepared prefix and newer exchanges together.
- `ReplyStyle`, `ReviewPlan` and `ReplyReviewer` handle length cues, typed decisions and review deadlines. `Transport` and `SseLineParser` handle streamed responses.
- `Participation`, `TurnTaking` and `TurnUi` handle optional pauses, local overrides and written returns. `MessageTiming` groups several parts before a send.
- `VoiceService`, `LiveSpeech` and `Overlap` orchestrate speech. `MeetingService`, `MeetingVault` and `Listener` handle the separate recording and transcript journal.
- [JVM tests](app/src/test/java/org/wholemachine/tally) and [instrumentation tests](app/src/androidTest/java/org/wholemachine/tally) cover logic and application behavior.

## License and dependencies

Tally’s original source is [MIT-licensed](LICENSE). Third-party software and models retain their own terms. See the [license notices](NOTICE) and [app notices](app/src/main/assets/licenses).

- [Gradle wrapper](https://gradle.org/release-checksums/), [sherpa-onnx v1.12.36](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.12.36), and [ONNX Runtime](https://github.com/microsoft/onnxruntime).
- [sherpa-onnx keyword models](https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models), English GigaSpeech Zipformer 3.3M, 2024-01-01. The bootstrap script extracts the three int8 ONNX files and token vocabulary. The Tally phrase list is part of this repository.
- [Jump3r 1.0.5](https://repo.maven.apache.org/maven2/de/sciss/jump3r/1.0.5/), a Java MP3 encoder distributed under LGPL 2.1 or later. Its JAR is a separate build dependency. The [source archive](https://repo.maven.apache.org/maven2/de/sciss/jump3r/1.0.5/jump3r-1.0.5-sources.jar) and [license](NOTICE/LGPL-2.1.txt) are available separately.
