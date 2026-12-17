# Tally for Android

**Write to an AI today, pick up the conversation tomorrow, and see which earlier letters came back.** Tally keeps each correspondence in SQLite on your Android phone. You choose the voice, decide what stays in context and can look at the exact text before you send it.

**[Download the signed APK](https://github.com/bochen2029-pixel/Tally/releases/download/v0.12.2/Tally-0.12.2.apk)** · **[APK and guide in one ZIP](https://github.com/bochen2029-pixel/Tally/releases/download/v0.12.2/Tally-0.12.2.zip)** · **[Read the phone guide](docs/Tally-Phone-Guide.pdf)** · [Release notes and checksums](https://github.com/bochen2029-pixel/Tally/releases/tag/v0.12.2)

Android 8 or newer · Version 0.12.2 · MIT-licensed source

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

## New in 0.12.2

**Twenty fixes from a functional review of the 0.11 features.** A short note is never answered hours later, and a held letter by post comes in the morning. The tally reads bets and their dates better, a restore pauses a waiting letter instead of leaving it stuck, the bound volume keeps each letter’s lines and dates, the Lit window shows smoke while a reply is written, and the workshop’s Run again starts clean. The [release notes](https://github.com/bochen2029-pixel/Tally/releases/tag/v0.12.2) list every fix.

## New in 0.12.1

**Seventeen fixes from a functional review of 0.12’s new features.** Errand letters arrive on time after Tally leaves a letter unanswered, quiet hours count each background request once and still make late Write first plans, Ask a specialist leaves out exchanges you excluded from context, and Keep a copy no longer counts kept charts as photos. The [release notes](https://github.com/bochen2029-pixel/Tally/releases/tag/v0.12.1) list every fix.

## New in 0.12.0

**Tally can run an errand.** Ask her to look into something and she writes back later with the sources she checked, marking old ones and dropping duplicates. **Check again** repeats a search later and writes only if something changed. **Ask a specialist** puts one question to a second model with only the evidence you choose, then Tally answers in her own voice. **Quiet hours and a daily budget** hold anything Tally would start on her own while you’re away, and **Workshop results** keep a run with its code, input, files and SHA-256 hashes, under an optional monthly limit.

| An errand, written back | Exactly what a specialist gets | Quiet while you sleep |
| :---: | :---: | :---: |
| ![A letter marked Errand with three numbered sources](docs/screenshots/errand-letter.png) | ![The review naming the service, model and host before anything is sent](docs/screenshots/specialist-review.png) | ![Quiet hours from 9 PM to 9 AM and a budget of ten background requests a day](docs/screenshots/quiet-hours.png) |

<details>
<summary>See an errand’s sources, a specialist’s note and a kept workshop result</summary>

| Sources, checked | Tally answers, with the specialist noted | Where a result came from |
| :---: | :---: | :---: |
| ![The sources of an errand with one marked possibly stale](docs/screenshots/errand-sources.png) | ![Tally’s reply marked Specialist with the model that was asked](docs/screenshots/specialist-reply.png) | ![A kept workshop result with its provenance](docs/screenshots/workshop-result.png) |

</details>

Errands and specialists are off until you turn them on, and quiet hours and the budget are off by default. See the [phone guide](docs/Tally-Phone-Guide.pdf) on pages 76–91.

## New in 0.11.0

**Letters can take their time.** Tally can answer a long or reflective letter by post, one to twelve hours later, and a letter written after a pause carries the date so she knows time has passed. Keep score of friendly bets in **The tally**, save everything in one verified file with **Keep a copy**, and set a correspondence in type as a PDF with **Bound volume**. The **Lit window** home-screen widget shows when a letter is waiting, **Usage** counts requests per service, and the optional **Workshop** runs one Python task you approve on a temporary [E2B](https://e2b.dev/) computer with your own key.

| A reply by post | Keeping score | One file, checked |
| :---: | :---: | :---: |
| ![A long letter answered later, marked By post](docs/screenshots/by-post.png) | ![The tally with the score, two open wagers and a settled one](docs/screenshots/tally.png) | ![Keep a copy with a checked copy ready to restore](docs/screenshots/keep-a-copy.png) |

<details>
<summary>See the widget, a bound volume and the workshop</summary>

| A light in the window | Set in type | Approve the run |
| :---: | :---: | :---: |
| ![The Lit window widget on a home screen at night, with a letter waiting](docs/screenshots/widget.png) | ![A page of the bound volume with day headings and reply times](docs/screenshots/volume.png) | ![Approving a five-minute run on a temporary computer](docs/screenshots/workshop.png) |

</details>

Checks against the real services also fixed three older problems: background decisions for timing, planning and web search failed with OpenAI and with Refuseless models other than the default, and Kernel’s **Live view** and **Take control** never opened. See the [phone guide](docs/Tally-Phone-Guide.pdf) on pages 57–75 for every new feature.

## New in 0.10.1

**Tally knows when time has passed.** After two hours or a new day, your next letter carries the date and how long it has been since her last reply. Turn it on in **Settings → Reply style → Date letters after a pause** (on by default for new profiles with her original voice). This release also fixes year-less dates in recording search, spoken timers such as “seventy minutes” and “half an hour”, typing while a reply is read aloud, quiet turns with providers that wrap decisions in code fences, and later requests after a wordless photo.

## New in 0.10.0

**Type “let’s play Go” in chat.** A separate board opens. Each move can carry a short note. Tally can answer now or choose a delay of up to three days. Come back to the same position tomorrow. You can also open a temporary cloud browser with your own Kernel key.

| Your next stone | A numbered replay | A temporary browser |
| :---: | :---: | :---: |
| ![A nine by nine board with a reply from Tally](docs/screenshots/go-board.png) | ![Reviewing the first three plays](docs/screenshots/go-replay.png) | ![Review a host and time limit for Kernel](docs/screenshots/kernel.png) |

See the [phone guide](docs/Tally-Phone-Guide.pdf) on pages 50–53 for Go and pages 54–56 for Kernel.

## Connected records at a glance

Ask one question across Gmail, Calendar, Google Tasks and Tally’s Agenda. Review the matching records on your phone, choose what to share, then get one reply with numbered sources. Google access through Composio is optional and read-only.

| Search on the phone | Review the excerpts | Check the answer |
| :---: | :---: | :---: |
| ![Local results from multiple sources](docs/screenshots/records.png) | ![Two selected records ready for review](docs/screenshots/records-review.png) | ![Tally distinguishes a proposal from an invitation](docs/screenshots/records-answer.png) |

**Hands-free close-ups** can now be enabled directly in chat or from a saved named shot. Tally displays emphasis as italics or bold and keeps formatting asterisks out of both live speech and replay.

## Web lookup


Ask Tally to search in your own words, or let her decide when a question deserves a lookup. Try the globe beside the message field. Results arrive as one answer with sources. With Deepgram on, Tally can speak the first phrase while the rest is still coming in.

| Pick a provider | Ask for a search | Check the results |
| :---: | :---: | :---: |
| ![Provider choices and model ID](docs/screenshots/providers.png) | ![A sample answer with sources](docs/screenshots/web-reply.png) | ![Links returned by the search service](docs/screenshots/web-sources.png) |

<details>
<summary>See the meeting, camera and recording screens</summary>

Give Tally a meeting brief in your own words, decide whether she listens, writes to you or speaks to the room, and change the focus as the conversation evolves.

| Meeting preferences | Your invitation | A contribution to the room |
| :---: | :---: | :---: |
| ![Audience and initiative controls](docs/screenshots/preferences.png) | ![Tally shows the focus before recording](docs/screenshots/brief.png) | ![Simulated contribution with mute control](docs/screenshots/participant.png) |


| Hands-free setup | Caption search | An answer with sources |
| :---: | :---: | :---: |
| ![Permission and photo automation controls](docs/screenshots/camera.png) | ![Caption search controls](docs/screenshots/archive.png) | ![An answer with recording sources](docs/screenshots/sources.png) |

</details>

The [illustrated phone guide](docs/Tally-Phone-Guide.pdf) covers providers and web tools on pages 7–10, photos on pages 28–30, meeting invitations on pages 32–38, recording search on pages 40–41, automatic search on page 44, live replies on page 45 and connected records on pages 46–49.

## Start on your phone

1. Download **Tally-0.12.2.apk** or extract it from **Tally-0.12.2.zip**. GitHub’s automatic source archives are for building the app. Existing users can install the signed update over the previous release to keep their letters.
2. Open the APK in Downloads. If Android asks, allow installation from that source and turn the permission off again afterward.
3. Bring your own AI provider key. [Refuseless](https://docs.refuseless.com/quickstart) is the default. Tally connects directly from the phone using your account and credit. No personal VM, VPN or relay is required.

Deepgram adds dictation and spoken replies. TypeSafe JEV can check selected decisions. Both are optional for ordinary text chat. Join requires both keys. You can build and test the app without any keys.

Even a single “hi” has a receipt. One check means saved on your phone. Two green checks and **Read** mean a reply started or the model chose a pause or quiet ending. Auto passes simple greetings through unchanged.

Prefer fewer dashes? Turn on **Settings → Reply style → Remove em dashes**, then tap **Save reply style**. This local setting changes how this profile’s replies appear in chat and sound in speech. It works on earlier replies too. Your own messages, original tape and prompt stay unchanged. See page 12 of the [phone guide](docs/Tally-Phone-Guide.pdf).

## Providers and models

Tally keeps its original Refuseless default, `deepseek-v4.1-flash-abliterated-fast`. Upgrading preserves your saved connection. Use your own key for each service. No key ships with the app.

1. Paste a key under **AI provider key**. A recognizable prefix suggests a provider locally. If several providers could issue a key like yours, tap the green row and choose the destination. A suggested provider still needs a valid key.
2. Check the provider and endpoint. **List models → List now** asks that service for its catalog without sending your conversation. Choose an available chat model or type its ID. A listing does not guarantee access to a specific model or feature.
3. Select **Use this provider**, then **Begin** or **Save changes**. The selection applies to every profile, including future automated requests. You can switch back to a saved provider. If a request fails, Tally never retries it at a different provider.
4. **Auto** uses provider defaults for normal conversation. Selected models offer fixed reasoning levels. Short structured decisions may request lower effort. Account access, structured output, context length, streaming and image support vary. A high reasoning level can increase both latency and cost.

| Provider | Connection |
| --- | --- |
| Refuseless and direct DeepSeek | Chat Completions. These services use different keys. |
| OpenAI and Grok | Responses API |
| Anthropic | Messages API |
| Gemini | Google’s native streaming API |
| Azure OpenAI | Azure resource URL, API key and deployment name |
| Other | A trusted HTTPS API base, model ID and the matching Chat Completions, Responses or Messages format |

One encrypted connection per provider is kept on this phone, shared by profiles. **Other** holds one custom connection. A saved key stays tied to its destination and format. To remove a single connection, tap the provider row and choose its removal action. **Remove all provider keys** clears chat and DeepSeek web credentials, preserving letters and separate voice and JEV keys.

## Correspondence Go

Type **let’s play Go** in chat or say **Hey Tally, let’s play Go** in general hands-free mode. You can also open **Library → Correspondence Go**. Opening the board is local. One current game belongs to each profile. The conversation and board have separate histories.

- Choose 9 × 9 for a short game, 13 × 13 or the full 19 × 19. Black plays first. Choose White to let Tally open.
- Tap an empty intersection and confirm the coordinate. Tap the preview again to clear it. Zoom in and drag for a closer look. Coordinates skip I. Add a short note before you play or pass.
- Tally gets the active profile prompt, board, move history and recent game notes through the selected chat provider. The phone supplies legal points and group liberties. The model chooses its own move, note and delay in one call. It can play immediately or choose any time up to **72 hours** from the start of its turn. Pending replies stay out of replay and SGF. The app can request a move in the background. Each request can cost credit.
- Allow notifications for your turn. Android can delay work or alerts. Check the board for a retry if a request failed or the provider changed. A retry costs another call and keeps the original deadline. If no valid reply is ready by the deadline, Tally loses on time. Your turns are untimed. Turning off **Correspondence Go** in Circuit breakers stops new requests and leaves the clock running.
- Surround opposing groups to capture them. No suicide or repeated board positions. After two passes, mark dead groups and choose **Accept count** or **Resume play**. Chinese area counts live stones and surrounded empty points. White adds 6.5. The app leaves disputed groups to you. The three dots let you take back a turn, including its reply, or resign.
- Tap **#** for numbers or the curved arrow for replay. The history clock lists earlier games. Use **Save SGF** to export moves and public move notes, or **Open SGF for review** to replay locally. The reader accepts one UTF-8 line of play, up to 300 KB and 1,200 moves, on one of the three board sizes with 6.5 komi. It rejects handicaps, setup stones and branches. Imported games never initiate a model call. Export is a simplified game record, so keep your original file.

## Kernel browser

Type **Open example.org in Kernel**, or choose **Kernel browser** in Library or Settings. This optional service runs a separate browser on Kernel infrastructure. It uses its own key and your Kernel account’s credit. DeepSeek web search remains a separate tool.

1. Save a personal Kernel key for this profile. Enter a public HTTPS address without private tokens. If the site needs redirects or other assets, add up to five exact hostnames.
2. Choose 2, 5 or 10 minutes. Tap **Review destination**, inspect the URL and allowed hosts, and tap **Start browser**. Opening setup or canceling the review creates no browser.
3. Choose **Live view** to watch or **Take control** to interact directly. Confirm the site before acting. This version leaves sign-in, forms, purchases and account changes to you. Never share passwords, one-time codes or private browser links in chat. Tally has no direct 1Password vault connection. A cloud browser’s site fields are separate from the phone’s autofill controls.
4. **Read page text** collects a limited preview of the current page’s headings and paragraphs on an approved host. Review and trim the excerpt. Check your question, tap **Ask Tally about this** and confirm **Close and ask**. Tally waits for session closure before sharing the site name, edited text and question with the selected model in the usual chat context. The letter and answer remain. Web sources links to the site root. A separate voice service can receive the answer for playback.
5. **End session** leaves without sending anything to chat. Leaving the screen or backgrounding the app requests closure. A two-minute inactivity timeout and scheduled Android cleanup provide fallback. Timing can vary with connectivity, OS restrictions and browser activity. The time limit does not guarantee a maximum bill. If closure is uncertain, tap **Confirm closure** and check the Kernel dashboard. Manage spending limits in Kernel. Remove the saved key only after closure.

**What may leave the phone.** Kernel and the visited site can see your activity in the session. Tally keeps temporary viewer links in memory. Its separate encrypted Kernel credential is sent only to the Kernel API. No persistent browser profile or replay recording is requested. The passage preview can include sensitive text. Remove it before sharing. A missing host, site restrictions or unavailable Android WebView can prevent a page from working.

## Connected records

“What did my email and calendar say about the bookshop delivery?” Tally can put a proposal next to an invitation and a task. Each record keeps its own source, date and status. Check the originals before acting on a summary.

1. Open **Settings → Connected records**. Use a personal [Composio project](https://platform.composio.dev/) and your own project API key. If you have existing Google connections, enter their Composio user ID. Otherwise keep the generated ID. Tap **Save connection**.
2. Tap **Check accounts**. To sign in to a missing service, tap **Connect**, review the Google permissions in your browser and return to **Check accounts**. Composio may request wider permissions than Tally uses. This release only reads Google data.
3. Choose **Use** beside an account and confirm **Save a copy**. Choose one account per source for each Tally profile. Repeat for Gmail, Calendar and Google Tasks as needed.
4. Open **Library → My records** or tap the magnifying glass in Agenda. Type a subject or person. Try “bookshop”, “What is on my calendar tomorrow?” or “Check my inbox for delivery dates.” Asking from chat or via the ear can open the same review. If the question misses the shortcut, use My records directly.
5. Choose up to five results. Tap **Review with Tally**, check the excerpts, destination and question, and tap **Ask with … records** to send. Only the selected excerpts accompany the usual chat context. Tap **My sources** under the answer to see them again. If a saved item has since changed or disappeared, its old reference is marked unavailable.
6. To keep a local action, open a Google record’s **Details → Make to-do**, edit the title and choose **Add to Agenda**. Nothing is sent to Google. The local task stays until you manage it in Agenda.

**What is saved.** A refresh reads recent Gmail inbox headers and short previews, the primary calendar from 30 days ago through the next 60 days, and the default Google Tasks list, including completed tasks. Tally reads one page at first. Use **Load more** under Connected records for up to eight pages per source. Refresh checks the loaded page range again and can remove items outside the new range. A failed refresh keeps the last successful copy. Records can be partial, stale or missing.

**Privacy.** The Composio key is encrypted separately per profile. Use separate user IDs for separate sets of Google connections. Tally keeps imported records in ordinary app-private SQLite storage. Searching those copies is local. Speaking a question uses Deepgram. After you confirm sharing, your AI provider sees the selected excerpts. Answers remain in the correspondence and can appear in later context or voice playback. Composio and AI services may charge for use. This flow does not send record excerpts to web search.

**Disconnect.** Use **Remove** for one source or **Forget connection** for this profile’s Composio key and all its saved Google copies. Letters and local to-dos remain. Revoke the upstream connection separately in Composio or Google. In **Circuit breakers**, switch off **Composio** for offline access only, or **My records** to hide the feature.

## Web access

Open **Settings → Web access** in the profile you’re using. Turn on **Search the web**, add a **direct DeepSeek key** if you don’t have one saved, then tap **Save web access**. You can keep Refuseless as the chat provider. Saving a key alone leaves the tools off.

- Type “Actually, search online and find news about night trains.” For hands-free, tap the ear and start with “Hey Tally.” Explicit searches go directly to DeepSeek without waiting for a model to decide.
- Or tap the **globe**, enter your topic and choose **Use in message**. Check the preview and send. If a tool is off, tap the notice to open Web access.
- Enable **Read a page** separately. Type “Read https://example.org/ and summarize the page.” Use public URLs only. Keep private links, sign-in codes and sensitive details out.
- Tap **Web sources** under the reply to check the numbered claims against the actual titles, links and available publication dates. Open only destinations you trust. Confirm important facts in the originals.

**Let Tally decide** is optional and starts off. Try “What time did Apollo 13 splash down?” A short, self-contained question can trigger an extra decision by the chat provider. The app screens for common private topics but cannot recognize every sensitive detail. Say “don’t search” to skip the automatic lookup or turn the switch off for direct requests only.

**Use JEV first** adds an optional TypeSafe check. A positive score at or above your threshold (90% by default) goes directly to lookup. A lower score, timeout or unavailable JEV leaves the decision to the chat model. Without a usable decision Tally continues in ordinary chat. These choices apply to text and general hands-free chat. The passive photo and meeting listener has a separate purpose.

The search service gets the query, which can be the whole current question, or the public URL. JEV gets the current question if used. The chat provider receives selected conversation context and retrieved excerpts, then writes one reply. The phone keeps the letter and the source details. Each provider may charge you. A retry can repeat a lookup. **Edit message** lets you change a failed request. Circuit breakers can disable each tool across all profiles.

## Hear replies sooner

A reply like `*done*.` now appears as *done*. Deepgram speaks the word without reading formatting stars aloud. The original text remains on the tape.

In **Settings → Voice & JEV**, add your Deepgram key and choose **Speak replies to typed messages**, **Read replies aloud** for hands-free, or both. Save. In **Reply style**, keep review **Off** or choose **Observe**. **Review first** waits for a complete draft on eligible turns. Replies using retrieved excerpts skip draft review.

When the provider streams, Tally can show the first words and start speaking a phrase before the rest arrives. During the thinking phase the count reflects incoming updates. Only the answer goes to speech and the tape. Web searches, model deliberation and network buffering can delay the start. For immediate display without smoothing, switch off **Moving mark** in Circuit breakers.

With [Refuseless](https://docs.refuseless.com/guides/reasoning), choose **List models** under **Provider and model**. Pick your model to see its advertised effort settings. **Auto** keeps its default. If **Off** is available, try it for a quicker start. Save with **Use this provider** and **Save changes**.

## Invite Tally into a meeting

Try “Hey Tally, I’m going into a meeting. Focus on the order of operations and chime in whenever you want.” With a Deepgram key and AI provider credit, tap the ear in chat and speak once the listener is ready. Keep chat visible. You can also tap **Meetings → Write an invitation → Interpret brief** to type the same request.

For access from open chat, enable **Settings → Meeting preferences → Hear invitations in chat**, grant mic access and notifications, and save. That switch starts off. After a local wake match, Deepgram receives your words and a short audio lead-in. Your AI provider may interpret any wake request, including false triggers. Nearby voices can trigger it. Tap **Stop** to pause. A model decision prepares a plan. It cannot start recording.

### Choose the audience

- **Listen** keeps captions without automatic suggestions.
- **Whisper** puts a private suggestion on your screen. This is the initial fallback when your invitation leaves the audience unclear.
- **Join** proposes a spoken contribution to the room. Choose it for a meeting, turn on **Use JEV to spot clues** and enable the relevant services. At **Review and start**, confirm the agreement of everyone present and separately check **Allow Tally to speak to everyone this meeting**. Leaving the speech box unchecked keeps suggestions on screen.
- **Auto** follows your invitation. “Chime in when you want” leaves the audience open. Set the fallback to Whisper or Join. Review the actual choice before starting. Permission to speak lasts for one meeting.

Under **Meeting preferences**, choose Auto, Reserved, Balanced or Outspoken for initiative. Topic focus can be Auto, Prefer or Strict. “Focus on price” can bring a change in financing to your attention. “Only interrupt about price” limits the topic. Review the interpreted priorities for errors. You can adjust them in the preview before you confirm.

### During a meeting

Tap **Mute** to return to the screen. Leaving the live view also mutes spoken participation. The recorder continues until paused or stopped. **Resume Join** is available only in a meeting approved for speech. **Suggest now** requests a private cue.

Use **Change brief** during a Prompter session. Type or tap **Dictate a change** and say “Actually, watch the deadline now. Keep this between us.” Tap **Finish listening**, **Interpret brief**, review the focus, then tap **Apply change**. A change cannot enable the speaker. Dictated instructions are still recorded in the MP3. Captions handled as instructions are left out of transcript search. Pause recording for anything off the record.

Join is experimental. The group request uses recent room speech and focus topics. Keep private information out of the focus list. It leaves out the private notes field, past chat and private cues. Your AI provider proposes a sentence. JEV checks relevance and timing. Deepgram receives the text for speech. New words or a correction can cancel it. One microphone can pick up echoes, miss interruptions or confuse who is talking. If speech services are unavailable, check the screen. These calls can use credit. See **Circuit breakers** for Meeting invitations and Room speech.

## Hands-free photos

1. In **Settings → Voice & JEV**, save a Deepgram key for transcription and a TypeSafe key for finding named objects. No JEV key is needed just to take a photo.
2. Open **Settings → Hands-free photos**. Tap **Allow camera and mic** if needed. Pick **While using the app** for both. Tally checks existing grants on return. Android can withdraw grants or require another prompt.
3. Switch on **Listen when chat opens**. Switch on **Find the subject automatically** if you want to send named shots to TypeSafe. Tap **Save photo settings**. Both choices start off and belong to the current profile.
4. With the conversation visible and the listener ready, point the back camera and say “Hey Tally, take a picture of the lamp.” Hold still for the short preview. The original is saved privately. A smaller JPEG and your description go to TypeSafe if allowed. A match opens in close-up. Small targets keep more of the scene. **Full photo** shows the box. The percentage is an estimate of presence. Tap the image to hide or restore the controls.

When the chat offers **Enable close-ups**, tap it once to let Tally finish named requests automatically. On a named photo waiting at Find, tap **Find & remember** to handle this picture and future ones. **Find once** leaves automatic lookup off. Nearby voices may trigger shots. Named lookups send the image and subject to TypeSafe and may incur charges.

Use “Hey Tally, take a photo” to keep the photo local. A failed or uncertain lookup still leaves the original. Open the image menu for **Take a photo**, **Saved photos** or **Choose from phone**. Reopening a saved result uses local framing. You can search again with **Find with JEV**. **Attach full photo** adds a reduced, uncropped copy to the draft. Sending the letter shares it with your AI provider. Deleting a camera original does not remove copies in letters.

The open-chat listener uses local wake detection. A match sends a short lead-in and your words to Deepgram. Nearby voices can trigger it. Get permission from anyone you photograph. Stop pauses the listener. Save the photo settings again to resume. The ear starts a separate general voice session. No background camera or automatic chat attachment is involved. Camera and JEV · photo have individual circuit breakers.

## Find a recording

Open **Settings → Search recordings** or **Meetings → History → Search recordings**. Try “lease offer”, “lease yesterday”, “offer from Dec 1 to Dec 15” or “rent 2026-12-01 09:00 to 2026-12-01 12:30”. **Play at** replays about 15 seconds around a caption. Date filters use the phone’s local time and the recording start plus the audio offset. Pauses can shift the clock estimate.

Search is local to the open profile. It ranks matching caption words using SQLite full-text search and BM25. It can miss paraphrases. Only saved speech from finished or interrupted recordings is indexed. An MP3 recorded without captions contains no searchable text. Suggestions, bookmarks and AI reviews are excluded.

- **Recall recordings when I ask** permits up to three matches with nearby text, titles, dates and offsets to travel with an eligible question to your AI provider. Try “Do you remember who approved the lease offer?” in chat or with the ear button. The source MP3 stays local. A typed draft can be checked with **View context**.
- **Related questions too** permits other questions with two or more matching terms. **Answer from open chat** accepts direct recall requests while the automatic photo listener is active. Use the ear for a general voice conversation.
- **Recording sources** under the answer opens the matches for review and playback. Sources show what was sent. Check the words against the audio. Deleting a meeting removes its searchable captions. Earlier answers or excerpts copied into letters remain. The recording recall breaker stops automatic retrieval. Local search is separate.

## Try a conversation

1. Launch Tally, paste your key and keep the [default personality](app/src/main/assets/tally.txt) or edit it. Tap **Begin**.
2. Try “I'm opening a bookshop that only opens after dark. Nothing too cute.” Then change one detail. “Put it inside a railway station. What changes?”
3. Open **Settings → View context** to see which words will go with a draft. Tap the mark above a reply to see the illustrated lake in the light of the hour it was written.
4. Choose **Library → New correspondence** for a fresh identity. Each profile has its own history, prompt revisions, drafts, meetings and agenda. Chat and voice keys are shared. Kernel, Go and Composio are separate per profile.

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
| Text and photos | The selected model provider receives the prompt, chosen messages, temporary guidance and the current photo. |
| Web access | DeepSeek receives search terms, a supplied link or an eligible question when automatic search is enabled. Retrieved excerpts go to the selected chat provider. |
| Dictation and audio replies | [Deepgram](https://developers.deepgram.com/) receives audio for Nova-3 transcription and text for Aura-2 Thalia speech. |
| Optional checks | [TypeSafe JEV](https://docs.typesafe.ai/) receives inputs for the checks you enable. These can include transcripts, draft replies and relevant excerpts. Image lookup sends a JPEG and description when requested or for named shots with automatic lookup enabled. |
| Local recording | **Meetings → MP3** saves a private recording on the device. Captions send room audio to Deepgram. Prompter adds a brief and selected transcript passages for your AI provider, with optional text checks by JEV. |
| Agenda | Ordinary to-dos and dated reminders are local. **Write first** permits additional paid planning and check-in requests. Android may delay scheduled work. |
| Meeting invitations and Join | Your AI provider interprets a spoken or typed brief. For an authorized room, JEV checks a proposed sentence against recent lines and Deepgram synthesizes speech. |
| Correspondence Go | The active provider receives the profile prompt, board, moves and recent notes. Each turn can trigger a paid request. |
| Kernel | Optional cloud browser sessions use your own API key. The site name and the passage you review can go to your chat provider after approval. |
| Connected records | Composio handles account links and manual Google reads. Only the records you choose go to the chat provider with the normal chat context. |
| Recording recall | Optional excerpts from this profile go to your AI provider with relevant questions. Local keyword searches and MP3 replay stay on the phone. |
| Turn taking | Opt-in paid timing calls send the message, prompt excerpt and up to two recent exchanges to your AI provider. An optional JEV check on a proposed pause sends the current and recent text to TypeSafe. A delayed reply can use a paid call in the background. |
| Letters by post | Choosing a later reply is the same paid timing call, with your local time. The reply itself is an ordinary paid request, made up to twelve hours later while the app may be closed. |
| Dates on letters | A short line with your phone’s local date and time and how long ago the last reply was goes to your AI provider with that one letter. |
| Workshop | [E2B](https://e2b.dev/) receives your own E2B key, the code you approve and your input. Drafting code and asking about the result each send one paid request to your AI provider, which never receives the E2B key or the output files. An optional monthly limit caps the minutes. |
| Ask a specialist | The specialist’s provider receives your question and only the evidence you tick, through its own saved key. Not your prompt, memory or other letters. One paid request; asking Tally about the answer is another. |
| Errands | When an errand runs, DeepSeek receives the search for a web errand, and your AI provider receives your prompt, the question and the gathered sources in one paid request. Check again repeats the search and makes no model request when nothing changed. |
| Keep a copy, Bound volume, The tally, Lit window, Usage, Quiet hours and Workshop results | Stay on the phone. A saved copy, book or result is not encrypted, so keep the file private. |

Hands-free listening starts when you enable it. “Hey Tally” and “Hi Tally” are detected locally. After a match, a short audio lead-in and your next utterance go to Deepgram. **Conversation mode** also streams during spoken replies and briefly afterward to let you interrupt. False wakes, echo and nearby voices can all affect the result. Get permission before recording people or sharing room audio.

The app encrypts provider keys with Android Keystore. Other history, recording and photo files use app-private storage. There is no automatic cloud backup of that local record, and uninstalling the app or clearing storage removes it. **Settings → Keep a copy** saves everything in one verified file that you can restore on this or another phone. Saved service keys only open on the phone that sealed them.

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

Use a clean disposable emulator with an emulated back camera. The camera test takes a frame from that synthetic device. Replace `emulator-5586` with its serial from `adb devices`.

```powershell
powershell.exe -NoProfile -File tools/audio-fixtures.ps1
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb -s emulator-5586 install -t -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5586 install -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5586 shell pm grant org.wholemachine.tally.dev android.permission.POST_NOTIFICATIONS
adb -s emulator-5586 shell pm grant org.wholemachine.tally.dev android.permission.RECORD_AUDIO
adb -s emulator-5586 shell pm grant org.wholemachine.tally.dev android.permission.CAMERA
adb -s emulator-5586 shell am instrument -w org.wholemachine.tally.dev.test/org.wholemachine.tally.TallyRunner
```

Check the final instrumentation summary for failures. A test device can contain generated transcripts and screenshots even after tests finish.

## Source map

The [app sources](app/src/main/java/org/wholemachine/tally) are Kotlin and Jetpack Compose with a Java MP3 encoder wrapper.

- `Tape`, `Exchange`, `Memory` and `HistoryLane` keep the append-only conversation, hash chain, per-profile settings and recall index. A background worker prepares the index while new turns accumulate. The next request can use the prepared prefix and newer exchanges together.
- `ReplyStyle`, `ReviewPlan` and `ReplyReviewer` handle length cues, typed decisions and review deadlines. `Transport` and `SseLineParser` handle streamed responses. `ReplyFlow` smooths incoming text separately from speech.
- `Participation`, `TurnTaking` and `TurnUi` handle optional pauses, local overrides and written returns. `MessageTiming` groups several parts before a send.
- `VoiceService`, `LiveSpeech` and `Overlap` orchestrate speech. `MeetingService`, `MeetingVault` and `Listener` handle the separate recording and transcript journal.
- [JVM tests](app/src/test/java/org/wholemachine/tally) and [instrumentation tests](app/src/androidTest/java/org/wholemachine/tally) cover logic and application behavior.

- `LensCamera`, `PhotoSetup` and `PhotoUi` use CameraX, per-profile storage and local framing. `RecordingIndex` and `ArchiveQuery` rank saved speech.

- `Invitation`, `InvitationReader`, `MeetingOptions` and `ChangeBrief` interpret owner requests. `Listener` and `RoomFloor` check current speech, time and authorization.

- `Providers`, `ModelDirectory` and `ProviderWire` bind the chosen key, destination, model and protocol. `WebLookup` and `WebPanel` work with `WebRequests` and `WebDecision` to manage explicit and optional automatic lookups through [DeepSeek Search and Fetch](https://api-docs.deepseek.com/guides/search/).

- `ConnectedReader` checks [active Composio accounts](https://docs.composio.dev/reference/api-reference/connected-accounts/getConnectedAccounts) for this user and pins the account on each [tool execution](https://docs.composio.dev/reference/api-reference/tools/postToolsExecuteByToolSlug). Three allowed actions read [Gmail](https://docs.composio.dev/toolkits/gmail), [Calendar](https://docs.composio.dev/toolkits/googlecalendar) and [Tasks](https://docs.composio.dev/toolkits/googletasks). Each refresh uses a fixed tool and argument set. The model cannot provide a tool name or an endpoint.
- `RecordCache` adds three tables in schema 3 without rewriting the tape. `RecordSearch` combines this bounded snapshot with Agenda. `RecordsDialog` shows what will accompany a question, then checks the content against the local snapshot again before sending. The source receipt uses fingerprints so clearing a source does not leave duplicate excerpts on the tape.

- `GoRules`, `GoGame`, `Goban` and `GoSgf` implement the local referee, independent persona turn, native Compose board and [SGF game record](https://www.red-bean.com/sgf/go.html). The game table is additive in schema 4. `GoStore` checks the game revision before accepting a move and uses [WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) to deliver a pending reply. The player needs no separate Go engine or server.
- `KernelBrowser` uses [Kernel’s API](https://api.onkernel.com/spec.json) for a named temporary session, fixed page reader, scoped [live view](https://www.kernel.sh/docs/browsers/live-view) and deletion. `KernelPage` holds only a temporary preview. [1Password’s Android autofill](https://support.1password.com/android-autofill/) is not integrated with the remote viewer.

- `Dateline` gives a letter written two hours or a day after the last reply a dated first line. `ReplyReviewer.deliver` adds it to the request only; it is never saved. `ByPost` lets the Room for quiet decision answer a long or reflective letter 1 to 12 hours later through `Delayed` and its worker.
- `Wagers` and `WagerText` keep per-profile bets in the additive schema 5 `wagers` table, with local phrase matching for bets found in chat and a 6 PM reminder. `Usage` counts calls, failures and body bytes per day and service with an OkHttp interceptor, in the schema 5 `usage` table.
- `CopyKeeper` and `Backup` write one zip of SQLite snapshots, preferences, photos and optional audio with a manifest of SHA-256 hashes, read it back to verify it, and swap a checked restore in at the next start with a journal, rollback and one undo. `Volume`, `VolumePress` and `VolumeText` typeset a profile with Android’s `PdfDocument` and also write Markdown. `Widget` draws the Lit window.
- `Workshop` and `WorkshopBox` run one approved task in an [E2B](https://e2b.dev/docs) sandbox with no internet access and a 2, 5 or 10 minute limit, then bring back checked output files.

- `Quiet` gates every paid request Tally starts on her own (letters by post, Write first, Go moves while you’re away, errands) with quiet hours and a daily budget. `Consult` sends one scoped question and the chosen evidence to a second model under a neutral instruction, then hands an edited excerpt to Tally as untrusted evidence. `Errands`, `ErrandWork` and `ErrandText` run Look into it and Check again with WorkManager and check citations, duplicates and staleness before the letter. `Results` and `ResultStore` keep workshop runs with a provenance.json and SHA-256 hashes and count minutes for the monthly limit. Schema 6 adds the errands, results and workshop_time tables.

## License and dependencies

Tally’s original source is [MIT-licensed](LICENSE). Third-party software and models retain their own terms. See the [license notices](NOTICE) and [app notices](app/src/main/assets/licenses).

- [Gradle wrapper](https://gradle.org/release-checksums/), [sherpa-onnx v1.12.36](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.12.36), and [ONNX Runtime](https://github.com/microsoft/onnxruntime).
- [sherpa-onnx keyword models](https://github.com/k2-fsa/sherpa-onnx/releases/tag/kws-models), English GigaSpeech Zipformer 3.3M, 2024-01-01. The bootstrap script extracts the three int8 ONNX files and token vocabulary. The Tally phrase list is part of this repository.
- [Jump3r 1.0.5](https://repo.maven.apache.org/maven2/de/sciss/jump3r/1.0.5/), a Java MP3 encoder distributed under LGPL 2.1 or later. Its JAR is a separate build dependency. The [source archive](https://repo.maven.apache.org/maven2/de/sciss/jump3r/1.0.5/jump3r-1.0.5-sources.jar) and [license](NOTICE/LGPL-2.1.txt) are available separately.
