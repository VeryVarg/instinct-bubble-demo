# Instinct Bubble for Android

**PRD v0.2 · Pilot proposal**  
**Decision owners** Instinct founder, product lead, and Android lead

## Decision

Approve a technical proof that a former WhatsApp user can sign into the Android app and get a useful reply based on context Instinct already has permission to use. If that works, run a 14-day pilot with 20 affected users to see whether **they reach for Instinct again when a question starts in another app.**

## User, problem, and opportunity

Start with Android users who lost access to Instinct in WhatsApp **and had already used the chat to share something they wanted help with**. Ask each recruit to describe the last time they shared text, a photo, or audio with Instinct and what they did the next time that need came up. This keeps the pilot focused on people with an existing workflow and gives the team a recent example to test against.

Instinct’s founder said that Meta’s restrictions would affect availability through WhatsApp in most countries from December 14, 2026. Community posts point to frustration and uncertainty about where to continue. They establish examples of demand. How many users face this problem, how often it occurs, and whether the Android app already solves it well remain open questions. [Founder announcement reported by Engadget](https://www.engadget.com/2342919/meta-is-banning-instinct-from-whatsapp-in-the-us-and-most-other-countries-founder-says/) · [Instinct community discussion](https://www.reddit.com/r/Instinctai/comments/1yi6lkn/instinct_is_leaving_whatsapp_on_dec_14_what_are/)

The user wants to ask the Instinct that already knows their preferences, give it the item they are looking at, and return to their conversation. Bubble gives them two ways to do that. They can tap or hold an opt-in overlay for a quick question. They can also use Android Share to open a draft with selected text, images, or audio. The same flows can extend to other compatible apps. Some screens hide overlays, and source apps control what they make available to share. [Instinct product overview](https://instinct.com/) · [Android overlay behavior](https://developer.android.com/about/versions/12/features#hide-application-overlay-windows)

## Pilot scope and requirements

Integrate with the existing Android app and use its sign-in and Instinct’s backend. The first walkthrough should be simple. A user shares a screenshot from WhatsApp, sees it in the draft, asks a question, gets a relevant reply, and returns to the chat. A second walkthrough tests a text or voice question from the bubble in another compatible app.

| ID | Requirement | Acceptance criteria |
| --- | --- | --- |
| P0-1 | **Continue with the existing account** | A returning user signs in through Instinct’s supported flow and gets a relevant answer to a question that depends on a previously saved preference. Test two accounts with different saved preferences. Expiry, sign-out, and account switching block access to the previous account’s replies and drafts. If authorized context is unavailable, Instinct can ask the user for it. |
| P0-2 | **Ask and return** | From WhatsApp and a second compatible app, the user can open the panel, type or record a question, read the reply, and return to where they started. Recording has visible feedback and a cancel action. Pilot recordings enter a draft for review and explicit Send. Verify that the bubble can be moved and turned off and that a reply arriving while the panel is closed shows a badge. |
| P0-3 | **Review what goes to Instinct** | Android Share opens a draft for review for supported text, images, audio, and a multi-image selection. Users can remove items and add a question. Verify that opening, removing, or discarding sends no draft content and that only the remaining items are sent on Send. A failed request keeps the draft available for a deliberate retry. A retry after a timeout creates at most one chat turn. |
| P0-4 | **Recover from platform and network limits** | Test denied or revoked overlay and microphone permissions, denied notifications, service interruption, unavailable file access, oversized items, and offline send. When a screen hides overlays, the user can continue through Android Share where offered or open the Instinct app directly. [Android foreground service requirements](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone) |
| P1-1 | **Evaluate alternate input paths** | Test paste, the system photo picker, and supported cross-app and split-screen drag on pilot devices. Each imported item goes through the same draft and Send flow. Keep the experimental WhatsApp text gesture in prototype testing pending Android and Play review. [Google Play AccessibilityService policy](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en) |

**Data handling.** Use authenticated HTTPS. Scope pending requests and cached media to the signed-in account. Remove local copies when users remove items or discard a draft, and clear account-scoped drafts on sign-out or account switch. Apply Instinct’s retention and deletion policy to submitted content. Keep prompts, replies, attachments, transcripts, and direct identifiers out of pilot analytics. The feature operates on content the user selects and submits. [Instinct privacy policy](https://instinct.com/privacy-policy)

## How the team decides

Run the pilot on phones from at least two manufacturers. Cover the oldest Android version supported for the pilot and a current version. Compare paired, comparable WhatsApp tasks using Bubble and the current Instinct Android app under the same account. Alternate the order between participants. Record where each flow begins, whether it finishes, how long it takes, and whether the reply helps. Observe the rest of the pilot without task prompts to learn whether participants return when they have a real question.

| Signal | Proposed threshold | How to count it |
| --- | --- | --- |
| **Unprompted return (primary)** | ≥40% | Among people who get a first reply they mark useful and have seven days of follow-up, count those who complete another request on a different day within those seven days. Exclude assigned test tasks from return use. |
| **First useful reply** | ≥80% | Share of people who begin setup and mark at least one reply useful during the pilot. Include setup drop-offs in the denominator. |
| **Time to reply for shared content** | ≥25% lower | Compare median time from selecting an item to seeing a reply on completed task pairs. Report failures and drop-offs for both flows alongside the timing result. |
| **Unintended uploads or cross-account disclosures** | 0 | Check during acceptance and throughout the pilot. Pause on a confirmed incident. |

**Before inviting users.** Backend engineering verifies same-account continuity and account isolation. Android engineering passes the P0 checks on the device matrix and produces the signed pilot build. Product and privacy reviewers verify permissions, disclosures, and content handling. If the account proof fails, run usability sessions with sample data and defer the personalized pilot.

**After the pilot.** Expand if the privacy checks pass and all three product thresholds are met. Otherwise, use the first failed step, paired task results, and interviews to decide what to fix before widening access. Record setup starts, permission outcomes, request type, replies, errors, ratings, and elapsed time under a pseudonymous participant ID. Track Bubble opens and Android Share entries separately to see which path users choose. Report raw counts as well as percentages. These thresholds are decision rules for a small pilot and have no measured baseline yet.

## Appendix · What has already been built

The inventory reflects the current source. Device behavior and the supplied phone-test APK remain unverified.

| Area | Prototype behavior |
| --- | --- |
| Setup and controls | Starts and stops a microphone foreground service from the setup screen. Checks microphone and overlay permissions, offers optional notifications with a stop action, and links to battery settings. The current build config sets Android 11 as the minimum and API 34 as the target. [Setup screen](app/src/main/java/com/instinct/bubble/MainActivity.kt) · [Build configuration](app/build.gradle.kts) |
| Overlay and chat | Tap opens an expandable chat panel and requests the keyboard. The bubble can be dragged, snaps to a screen edge, and remembers its position. The panel shows request progress and errors. A badge marks a reply or error while the panel is closed. [Bubble service](app/src/main/java/com/instinct/bubble/bubble/BubbleService.kt) · [Chat panel](app/src/main/java/com/instinct/bubble/bubble/ChatPanel.kt) |
| Voice | Hold to record with visual and haptic feedback. Drag away before release to cancel. In relay mode, release adds the clip to the draft. With a mock or custom server and an empty context draft, release sends it directly. The composer microphone also adds a clip to the draft. Bubble recording has short-clip handling and a two-minute cap. [Bubble service](app/src/main/java/com/instinct/bubble/bubble/BubbleService.kt) · [Voice recorder](app/src/main/java/com/instinct/bubble/bubble/VoiceRecorder.kt) |
| Content entry | Android Share accepts supported text, images, and audio, with multiple items where supported. Cross-app drag works with supported sources and Android file grants, including a split-screen drop target in setup. The composer accepts pasted text and the system photo picker allows multiple images. With the bubble off, a valid share stages the items and opens setup. [Share entry point](app/src/main/java/com/instinct/bubble/ShareContextActivity.kt) · [Photo picker](app/src/main/java/com/instinct/bubble/PickPhotosActivity.kt) · [Import handling](app/src/main/java/com/instinct/bubble/chat/ContextImporter.kt) |
| Review and reset | Drafts show text excerpts, image thumbnails, or audio labels. Users can add a note and remove items. Limits are five items, 20 MiB total of cached media, and 16 MiB per imported file. The app reports failed or partial imports. Chat and draft state live in memory, media copies use private app cache, and setup offers a confirmed local chat and draft reset. [Draft handling](app/src/main/java/com/instinct/bubble/chat/ContextDraft.kt) · [Import limits](app/src/main/java/com/instinct/bubble/chat/ContextImporter.kt) · [Setup screen](app/src/main/java/com/instinct/bubble/MainActivity.kt) |
| WhatsApp text gesture | Android 13+ users can read an in-app disclosure before enabling the Accessibility service in system settings. The two-finger gesture selects visible text and an accepted drop stages it for review. Images and audio use supported sharing or file imports. [Setup disclosure](app/src/main/java/com/instinct/bubble/MainActivity.kt) · [Gesture service](app/src/main/java/com/instinct/bubble/bubble/PinchAccessibilityService.kt) |
| Replies and test tools | Offline mock replies cover text and voice. The local OpenAI relay handles recent chat turns, images, and audio transcription after Send, with a labeled preview when no key is configured. Custom-server mode supports text and direct voice with a configurable URL, user ID, and optional bearer key. Shared drafts require the relay in the demo. The local mock server exercises the integration contract and can save test recordings. The repo includes relay regression tests. Remote hosts require HTTPS. [HTTP client](app/src/main/java/com/instinct/bubble/instinct/HttpInstinctClient.kt) · [OpenAI relay](tools/openai_relay.py) · [Mock server](tools/mock_instinct_server.py) · [Relay tests](tools/test_openai_relay.py) |

Durable local history, offline queuing, streaming, and in-chat audio playback are outside pilot scope. The pilot requires explicit retry for failed sends. [Developer handoff and known gaps](README.md#4-handing-this-to-instincts-developers)
