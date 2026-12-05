# Plan: a full Android keyboard with swipe typing and a voice key

Status: plan only (branch `full-keyboard`, 2026-12-02). Nothing is built yet.

## Goal

Turn the Android app from a voice-only keyboard used next to Gboard into a full keyboard:
every Persian and English letter on keys, swipe (gesture) typing, word suggestions, and a
**mic key at the top left** of the toolbar that starts our Google dictation engine (`android/core`).
The user can type, swipe and dictate in the same keyboard without switching.

The Mac and Windows apps and the shared engine in `android/core` are not affected.

## What the 2026-12-02 tests showed

Tested on the `pd35` emulator (Android 15) with synthetic swipes. A tool sent
raw touch events along a path through the key centres, with small jitter and slower movement near each letter.

| Keyboard | Correct first choice, 60 common Persian words |
|---|---|
| HeliBoard 4.2 + Google's old gesture library + experimental Persian dictionary | 56 / 60 |
| Gboard 14.2 (Persian layout) | 57 / 60 (لطفا → لطفاً counted as correct) |

- HeliBoard has **no Persian dictionary built in**, so Persian swipe does nothing until one is added.
  The project's dictionary repository has `main_fa_ir__experimental.dict` (about 1.5 million words, next-word data,
  CC BY 4.0). With it, Persian suggestions, next-word prediction and swipe work.
- Swipe needs Google's closed-source `libjni_latinimegoogle.so`. HeliBoard pins the accepted file by SHA-256
  (`JniUtils.java`; arm64: `b1049983…754f`), and the user supplies the file. It cannot be shipped in our app.
- HeliBoard's errors were two other valid words (بازار → ابزار, مدرسه → پرسه) and two odd ones (پول → ول, بچه → دوم).
  Both keyboards once lost a first «پ», which is probably the test tool.
- Limits: synthetic paths are cleaner than a real finger, and Gboard's models probably cope better with sloppy
  paths. Real typing on the phone is still the deciding test.

## Decision 1: which code base

| Option | License | Work | Notes |
|---|---|---|---|
| **A. Fork HeliBoard** (recommended) | GPL-3.0 (the keyboard app must become GPL) | Smallest | Already has the Persian layout with ZWNJ key, suggestions, dictionary import, gesture-library import with checksum, themes, number/phone/password layouts, clipboard and emoji. Maintained; we can merge upstream fixes. |
| B. Start from AOSP LatinIME | Apache 2.0 (stays compatible with our MIT) | Large | The original that HeliBoard is based on: old build (Android.mk / ndk-build), no Persian dictionary import, no gesture-library import, dated UI. Months of modernising that HeliBoard has already done. |
| C. Write our own keyboard | MIT | Largest, and no swipe | The closed gesture library expects the LatinIME Java/JNI interface, so our own keyboard could not use it. |

With option A, the Android app (or the whole repo) moves from MIT to GPL-3.0. The voice engine is our own
code, so the user can relicense it. The source is already public, which GPL requires.

**Decided 2026-12-02: option A.** The user agreed that the Android keyboard becomes GPL-3.0. HeliBoard v4.2 is in
`android/keyboard/` (git subtree, its `LICENSE` and notices kept); our engine in `android/core` stays MIT and is
used by the GPL keyboard, which MIT allows.

## Status of the first preview (branch `full-keyboard`, 2026-12-03)

- Builds `android/keyboard` with `:core`; release-signed with our key. applicationId `ir.boorghany.persiandictation`
  with a `.preview` suffix for now, so the preview installs next to the published voice-only keyboard. Name
  "Persian Keyboard (preview)", version 1.1.0, arm64 only.
- Mic key pinned on the suggestion strip by default (red while listening), hidden in password and email fields.
  Code: `helium314/keyboard/latin/dictation/VoiceDictation.kt` plus small hooks in `LatinIME`, `InputLogic`,
  `InputAttributes`, `ToolbarUtils` and `SuggestionStripView`, all marked "Persian Dictation".
- Persian dictionary bundled as `assets/dicts/main_fa.dict` (`main_fa_ir__experimental.dict` from
  codeberg.org/Helium314/aosp-dictionaries, CC BY 4.0).
- Build from a path without spaces: ndk-build (make) fails on "Persian Dictation" ("APP_BUILD_SCRIPT points to an
  unknown file"), so copy `android/{keyboard,core,signing}` elsewhere and build there. Needs NDK 28.0.13004108 and
  build-tools 37.0.0; Gradle with `-I ~/.gradle/myket-mirror.init.gradle`.
- Emulator test 2026-12-03 (pd35, gesture library added by hand): swipe bench 59/60; mic key with
  `test-input.wav` (Android/data/<package>/files) typed the expected «غیر از متن پیامک می‌خوام یه شماره یا»; a word
  swiped while listening was typed once, no duplicates; log has no dictated text.
- Test hook: `test-input.wav` in the app's external files folder replaces the microphone (as in the voice-only app).
- 1.1.1 (build 27, the user's feedback on build 26):
  - On the first start, Persian (selected), the system languages and English are enabled. They are saved as
    ordinary entries, so each can be turned off later (`SubtypeSettings.loadEnabledSubtypes`). Before, only the
    system languages were enabled.
  - "Gesture typing" is always in the main settings. Without the library, the screen offers to load it.
    Before, the loader was hidden under Advanced.
  - The UI already follows the system language (HeliBoard has a Persian translation; checked on the emulator in fa-IR).
    The app name, settings title and spell-checker name are now ours, in Persian on a Persian phone.
  - 1.1.2 (build 28): with no library, the Gesture typing screen offers «روشن کردن تایپ اشاره‌ای (سوایپ)». After the
    person agrees in one dialog, the arm64 library is downloaded from a fixed commit of erkserkserks/openboard
    (raw.githubusercontent.com, then jsDelivr, then github.com), its SHA-256 must equal HeliBoard's pinned value or it
    is not installed, and the settings reopen with swipe on (`DownloadGestureLibPreference.kt`). HeliBoard's
    gesture-data-gathering prompt and menu are turned off. Setup wizard step 2 never advanced on the user's HyperOS
    phone: it reads only `Settings.Secure.DEFAULT_INPUT_METHOD`; now it also asks `getCurrentInputMethodInfo()`
    (Android 14+) and counts our running IME service (`LatinIME.sServiceRunning`). Emulator: download, checksum,
    reopen and the wizard all OK; HyperOS still to be confirmed by the user.
  - 1.1.3 (build 29): the setup wizard offers the swipe download in steps 2 and 3 (shared `GestureLibDownload`), scrolls
    when its rows don't fit, and step 2 shows a diagnostics line (`currentImeDiagnostics`: secure setting,
    getCurrentInputMethodInfo, service flag, SDK) because build 28 still didn't leave step 2 on the user's HyperOS phone.
  - Key font: HeliBoard can load a font file (Appearance → «تنظیم قلم دلخواه از فایل»). IRANYekan is a paid
    font from fontiran.com ("all rights reserved"), so it can't be bundled in this public GPL app.
  - 1.1.4 (build 30), design pass: Vazirmatn is the default font of the keyboard and the settings; keys are flat
    rounded shapes (Rounded style with borders); neutral Gboard-like light/dark palettes and a strong action key; only
    digit hints on the top row; Arabic-script labels drawn at 0.76/0.72 of the Latin size
    with a slightly higher baseline (0.88 still touched the key edges); the light theme's action key uses the strong
    accent (it was the pale system_accent1_200); a redesigned setup wizard
    (step indicator, one filled button); Persian strings rewritten without English in parentheses; the About screen
    trimmed. Lint NewApi fixed in the voice key's permission check (API 21–22 would have crashed). Users who saved their own style, colours or hint order keep them.
  - Credits: Fonts: Vazirmatn 33.003, SIL OFL 1.1, https://github.com/rastikerdar/vazirmatn
    (`android/keyboard/LICENSE-OFL-Vazirmatn.txt`, also in the app under About → «قلم وزیرمتن»).
- Not yet: the voice-only mode, `ShownText`, submit waiting for the last final, setup screen, dev-mode recordings,
  the mic key's exact place (top left).

## Decision 2: other choices to confirm

- **Keep the voice-only mode?** Option: a setting that hides the letter keys and shows today's voice panel,
  for people who want to stay with Gboard. Recommended for the first release, so current Bazaar users keep what they have.
- **Gesture library:** the setup screen explains the step and links HeliBoard's instructions. The import checks the
  pinned SHA-256 (HeliBoard already does this). Without the file, tap typing and voice work, and swipe is off.
- **Languages:** Persian and English layouts, with Persian first. The Persian dictionary is bundled (CC BY 4.0,
  attribution in About). English dictionaries are already in HeliBoard.
- **applicationId stays `ir.boorghany.persiandictation`** and the release key stays the same, so Bazaar sees an update.
  This is a big change, so the middle version number goes up (next free version, e.g. 1.1.0).

## Work plan

### Phase 1: bring in HeliBoard and build it

- Add HeliBoard v4.2 source as `android/keyboard/` (git subtree, history and notices kept) and include `:core`.
- Native code: HeliBoard builds `libjni_latinime` with the NDK. `dl.google.com` is blocked here, so the NDK comes
  from the Myket mirror's SDK list, and Gradle runs with `-I ~/.gradle/myket-mirror.init.gradle`. Never commit mirror URLs.
- Set our applicationId, name, icon and signing. Keep the `com.android.inputmethod.latin` JNI class names that the
  gesture library binds to.
- Done when: the release-signed APK installs over the current app on the emulator, and Persian/English tap typing works.

### Phase 2: Persian dictionary built in

- Bundle `main_fa_ir__experimental.dict` as the Persian main dictionary, with attribution.
- Check the suggestions for common words and ZWNJ words (می‌خواهم). Add a corrections hook if needed. The voice
  path already has `Corrections`.
- Done when: a fresh install suggests Persian words without importing a file.

### Phase 3: the voice key

- Toolbar: a mic key at the top left. It stays on the left in RTL layouts, so the layout direction must be set explicitly.
  Tapping it starts and stops `ContinuousRecognizer`. While listening, the letter keys stay visible and the toolbar shows status and level.
- Port the behaviour from `VoiceInputService` into HeliBoard's input path:
  interim as composing text; finals committed; spacing around the cursor (`gapAtCursor`); a key pressed while
  listening first detaches the composing text (`detachComposing` / `sentWords`); submit waits for the last final;
  spoken «اینتر» runs the editor action; `ShownText`; and composing text removed by the app.
- HeliBoard's suggestion logic also uses composing text, so suggestions are paused while an utterance is composing.
- Password fields: the mic key is disabled (a password must never go to Google), and typing works. Number and phone
  fields use HeliBoard's number layouts. Today's "switch back to Gboard" behaviour is removed.
- Microphone permission: our setup screen asks for it, as today.
- Done when: the regression recordings, played in through `test-input.wav`, give the expected finals in a text field, and typing during dictation leaves no duplicates.

### Phase 4: setup, privacy, logging

- One setup screen: enable the keyboard, select it, grant the mic permission, add the gesture library (optional) and turn on dev mode (optional).
- Privacy: typed text never leaves the phone. Audio goes to Google only while the mic key is on.
  Typed keys are never logged, even in dev mode; dev mode keeps only voice logs and recordings, as today.
- Done when: a log review after a typing session shows no typed text.

### Phase 5: tests

- Core unit tests and the replay tool, as today.
- Keep the swipe test tool from 2026-12-02 in `android/tools/swipe-bench/` (raw touch events through the key
  centres, 60-word list). Run it on our build and on Gboard for comparison.
- Emulator checks: tap typing in both languages, layout switches, number/phone/password fields, voice while typing,
  light and dark themes, and the navigation-bar inset.
- Then the user's phone (HyperOS, real finger): the deciding test for swipe quality.

### Phase 6: release

- Version bump, `./gradlew :app:lintDebug` with no `NewApi` errors, release APK, GitHub release, and Bazaar update.
  The Bazaar listing text changes: it is now a full keyboard, and the privacy text above goes into it.

## Risks

- **GPL change** (option A): it is a one-way decision for the forked code.
- **Swipe needs a file the user adds themselves.** Many Bazaar users will not do it, so for them the keyboard has no swipe.
- **Experimental Persian dictionary:** its quality is unknown on real text, and colloquial words may be missing. Learning the user's own words helps over time.
- **Upstream merges:** HeliBoard changes often, so merges of our input-path changes may conflict. Keep our changes small and in few files.
- **App size:** about 20 MB for the app and 13 MB for the Persian dictionary.
- **Real-finger swipe quality** is not measured yet (see the test limits above).
