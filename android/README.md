# Drum Companion for Android

This is a separate native Kotlin Android application. It captures the device
microphone, estimates a basic pulse from detected attacks, and plays a
selectable sample-based drum groove locally. It does not depend on the desktop
Python application or a network connection.

This is an early prototype rather than feature parity with the desktop app.
The current version includes 3/4, 4/4, and 6/8 meters; rock, folk, and indie
styles; tight/relaxed feel, groove intensity, master-level, and live-mute
controls; and an onset-based tempo tracker with confidence, tempo-range, lock,
and half-/double-time controls, confidence-aware phase following, and pause
adaptation. The app also includes a local saved-groove editor, selection, and
preview.

## Build and run

1. Install Android Studio with Android SDK Platform 35 and a JDK compatible
   with Gradle 8.9, such as JDK 17 or 21. Newer Android Studio releases may
   bundle a JDK that is too new for this Gradle version.
2. Open this `android/` directory as a project in Android Studio and allow the
   Gradle sync to finish. The project includes the Gradle 8.9 wrapper.
3. Run the `app` configuration on a physical Android device.
4. Tap **Start listening** and grant microphone access when prompted. On
   Android 13 (API 33) and newer, also grant notification permission when
   prompted so the background session can show its ongoing notification.

From PowerShell, the debug APK can also be built with
`.\gradlew.bat assembleDebug` from this directory. The APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.

The app also supports Android 8.0 (API 26) and newer. Microphone permission is
required on all supported versions. If microphone access is denied, the app
does not start listening. On Android 13 and newer, denying notification
permission also prevents the session from starting.

## Tempo tracking

The tracker reports a BPM only while recent microphone attacks form a
consistent pulse. The default accepted range is 40–140 BPM; it can be adjusted
from 30 to 300 BPM as long as the maximum is at least twice the minimum. Change
the range while the session is stopped. Tempo lock is on by default, and
half-/double-time corrections are accepted only when they remain in range.
When confidence falls below the reliability threshold, the numeric BPM is
hidden and the app shows an uncertain or no-pulse state; confidence decreases
after attacks stop.

The noise-floor adjustment pauses while input remains above the detection
threshold and resumes after 2.2 seconds below it. This prevents sustained
guitar sound from continually raising the threshold above subsequent attacks.
The tracker also considers a sustained level rise across several short audio
blocks, while still requiring a significant increase before accepting an
attack.
When stronger attacks stand out from quieter subdivisions, the tracker looks
for a consistent pulse in the stronger attacks and uses those attacks for beat
alignment. It can also follow a consistent beat pattern among intermediate
attacks of uneven strength. Competing pulse patterns are treated as uncertain.
If the measured attack rate is outside the configured range and multiple octave
adjustments fit, the tracker leaves the tempo unavailable rather than choosing
an arbitrary one. Accents do not always identify the intended beat;
half-/double-time correction may still be needed.

After **Start listening** or **Resume**, the microphone listens immediately
while the drums remain silent. Accompaniment starts on a beat after the first
reliable pulse is detected, using the accepted tempo. Once accompaniment has
started, later musical pauses follow the pause behavior described below.

Half-/double-time corrections are retained against later automatic octave
estimates for the session. Phase following uses only reliable estimates whose
tempo is within 5% of the accepted tempo, and moves the next unscheduled beat
by at most 5% of a beat interval. Low-confidence or conflicting estimates hold
the current phase; audio already rendered or queued is not moved.

After tempo has been established, the default onset timeout is one bar in the
selected meter: four quarter-note beats in 4/4, three in 3/4, or two
dotted-quarter beats in 6/8. Once a pulse is established, detected attacks keep
the groove active even when their timing is too irregular for a reliable tempo
estimate. The accepted tempo and phase are held while tempo is uncertain.
The accepted tempo is held during a pause. The
full groove continues for one additional paused bar, then its level fades to
75%; after five paused bars the accompaniment becomes kick-only. A reliable
pulse restores the full groove. This musical pause behavior is separate from
audio-focus interruptions, which pause capture and playback entirely.

The 6/8 tempo is interpreted as dotted-quarter beats; each bar has two beats
divided into three eighth-note steps.

Deterministic generated-pulse tests verify 60, 90, and 120 BPM within ±5 BPM
and within six seconds. This is a test target, not a guarantee for every room
or instrument. On a Samsung A54, a guitar test at a metronome setting of
65 BPM produced estimates of 64–67 BPM for several seconds, with intermittent
uncertainty later in the test. The performer confirmed that accompaniment
started in time, followed their playing, adapted to a pause, and resumed.
Locked-screen playback, notification stop, and manual resume after an audio
interruption were also checked on that device. Speaker bleed and background
noise such as a fan can disrupt reliable onset detection. In particular, a
loud Bluetooth speaker can be detected as continuing activity and prevent the
groove from fading during a pause. Headphones or a lower speaker volume can
reduce this problem. Other tempos, playing styles, and devices have not been
comprehensively benchmarked.

## Live musical controls

Meter, style, feel, intensity, master level, and mute can all be changed while
the session is running; updates apply to upcoming audio without restarting the
session. The controls are labelled **Time signature**, **Style**, **Feel**,
**Intensity**, **Master level**, and **Mute drums**. Defaults are 4/4, Rock,
Tight, 80% intensity, 65% master level, and mute off. Rock uses a steady
kick/backbeat with eighth-note hats, Folk uses a lighter offbeat-hat pattern,
and Indie adds syncopated kicks with beat hats.

Tight feel keeps eighth notes straight. Relaxed feel shifts offbeat eighths by
5% of a beat in 3/4 and 4/4, and adds quiet ghost snares to alternate 4/4 bars
of the automatic Rock and Folk patterns. 6/8 remains straight. Intensity scales
the groove; automatic hats are omitted at or below 20%. Master level affects
the overall output. Mute silences drum output while microphone analysis and the
live session continue.

On one Samsung A54 with a Bluetooth speaker, live drums were silent when the
session started with Bluetooth already connected, although preview worked.
Turning Bluetooth off and back on during the live session restored sound on the
speaker. The cause is not yet known.

## Saved-groove editor

Tap **Saved grooves**, then **New groove** to name and edit a groove. Choose
3/4, 4/4, or 6/8 and tap numbered steps to toggle hits for any of the twelve
tracks; swipe the grid horizontally to reach the rest of the bar. Select a
track name to adjust its level with the slider above the grid. The editor uses
16 steps in 4/4 and 12 steps in 3/4 and 6/8. Changing to a shorter meter asks
for confirmation if hits would be
removed.

Tap **Save groove** to store it, and use **Edit** or **Delete** in the saved
groove list to change or remove it. Unsaved changes require confirmation
before leaving the editor. Grooves are stored in the app's private storage;
they are not synchronized with the desktop app.

Use **Select** in the saved-groove list to use that groove for live playback.
Its time signature is applied automatically. Selecting **Use automatic
groove**, or choosing a different time signature on the main screen, returns
to the automatic pattern. Style affects automatic patterns; feel, intensity,
master level, and mute also affect selected saved grooves.

Use **Preview** in the list or editor to hear a groove without microphone
capture. Preview in the editor follows changes to the draft, even before it is
saved. Tap **Stop preview** before leaving the editor or starting a live
session. A live or paused session must be stopped before preview starts; the
preview also stops when the app is backgrounded or loses audio focus. Preview
uses the current output settings and defaults to 100 BPM within the configured
tempo range.

## Drum samples

The app bundles twelve CC0-1.0 samples from the desktop starter kit, including
the [Fractanimal Acoustic Drum Kit](https://freesound.org/people/johnnydekk/packs/32722/)
by johnnydekk and additional sounds by bastianpusch, TheCoolManARM2, and
Neotone. The individual sources and license links are retained in
[`source-manifest.json`](app/src/main/assets/drums/source-manifest.json).

For Android, the source files were decoded, peak-normalized to 95%, and saved
as stereo 44.1 kHz 16-bit PCM WAV files, named after their instrument keys.
The source manifest's `closed hi-hat` and `open hi-hat` correspond to
`closed_hat.wav` and `open_hat.wav`. Samples are decoded before playback and
mixed locally; overlapping hits can clip, so lower **Master level** if needed.

## Background playback and interruptions

After you start a session, an ongoing notification shows its status. The
microphone listens immediately, and drum playback starts after a reliable
pulse. The session continues if you switch apps or lock the screen. Use **Stop**
in the app or the notification to end the session.

If a phone call or another app takes audio focus, the app pauses microphone
capture and drum playback. It stays paused after the interruption ends; it does
not restart automatically. Tap **Resume** in the app or in the notification to
continue. The app must reacquire audio focus before it resumes.
