# Drum Companion

Drum Companion is designed to support guitarists and solo performers with an
accompanying rhythm section. It listens for live playing and joins in with an
appropriate drum groove, adapting its style and dynamics to the performer. The
drums should sound natural, with a groove that feels expressive rather than
mechanical.

This program was created with the help of AI.

![Drum Companion web UI](docs/screenshots/web-ui.png)

## License

The project source code is licensed under the [MIT License](LICENSE). The
bundled drum samples are separately released under CC0 1.0; see the sample
credits below and `drum_companion/assets/drums/manifest.json`. The app icons
were generated with Claude and are not covered by the source-code license
notice.

## Quick start

This repository now includes a greenfield scaffold for the drum companion concept.

Install the application and its Windows desktop audio dependencies with Python 3.11 or newer:

```bash
python -m pip install -e .
```

Installation and automated tests do not require a microphone. Live capture requires an available input device and operating-system microphone permission. A separate native Android prototype is available in [`android/`](android/README.md); see its documentation for current limitations and setup.

## Android app (early prototype)

The separate Kotlin app captures microphone input, estimates a pulse, and plays sample-based grooves on the device. It supports multiple meters and styles, a local groove editor, and background sessions. Pulse detection is still being validated on real guitar input; see the Android documentation for current limitations.

Open the [`android/`](android/README.md) project in Android Studio to build and run it. Android microphone permission is required.

List available Windows microphone inputs:

```bash
python main.py --list-inputs
```

List available Windows drum-playback outputs:

```bash
python main.py --list-outputs
```

Start live analysis with sampled drum playback. Select an output index from `--list-outputs`; omit `--output-device` to use the default output:

```bash
python main.py --live --play-drums --output-device 3 --master-level 0.7 --onset-timeout-bars 1
```

`--onset-timeout-bars` accepts `0`, `1`, `2`, or `4` bars and defaults to `1`. It controls how long the app waits without detected attacks before treating an otherwise active input as musically inactive; zero makes the first onset gap eligible, while longer values preserve sparse playing longer. Once a tempo and groove have been established, the last groove continues at its current tempo and intensity through input silence and timeout inactivity until playback is manually stopped. When input returns, new reliable tempo and groove decisions update future bars without restarting the bar phase or moving already scheduled hits.

`--min-tempo` and `--max-tempo` (defaults `40` and `140`) set the BPM range the tempo analysis reports; estimates outside it are doubled or halved into the range, so the maximum must be at least twice the minimum. The web UI has matching "Min BPM" / "Max BPM" sliders that apply live.

Choose **Time signature** in the web panel for 3/4, 4/4 (default), or 6/8. The command-line equivalent is `--time-signature 3/4`, `--time-signature 4/4`, or `--time-signature 6/8`. For 3/4 and 4/4, BPM counts quarter notes; for 6/8, BPM counts dotted quarter notes, with two beats of three eighth notes per bar. The analyzer can use accents every three eighth notes to identify the 6/8 pulse and warns when that grouping is uncertain. It cannot reliably determine the musical beat or bar from every strumming pattern, so verify the tempo and alignment by ear. Changing the meter selects the automatic groove; selecting a saved groove restores its own meter. Changes affect future unscheduled bars, not hits already queued.

The editor uses 16 sixteenth-note steps for 4/4 and 12 for 3/4 or 6/8. Saved grooves retain their time signature; older grooves load unchanged as 4/4. The preview uses the groove's own meter. In 6/8, relaxed feel does not add eighth-note swing on top of the compound triple subdivision. Pause and onset timeout durations use the selected meter's number of beats per bar.

When a reliable pulse and audio timing are available at startup, drum playback starts on that pulse; otherwise it can align later by gradually adjusting future bars. Already scheduled hits are not moved. Input timestamps are used where available; otherwise the input device's reported latency provides an approximate timing reference. During silence, uncertain input, timing interruptions, or a conflicting half/double-tempo estimate, the existing phase is held. The analysis does not identify the time signature or the first beat of a bar, so it cannot guarantee that the groove's downbeat matches the musical bar. Timing estimates, room acoustics, and the microphone picking up the drums can also affect alignment.

The tight feel keeps eighth notes straight. Relaxed feel delays offbeat eighth notes for a 55% swing; rock and folk add quiet offbeat ghost snares, while indie does not. Intensity changes accompaniment strength and supplementary accents/hi-hat density; the core kick and backbeat remain while intensity is above zero. Master level independently controls overall output volume.

The analyzer compares plausible half- and double-time pulses and uses alternating strong strums as evidence for the slower pulse. Regular, equally strong strums can be inherently ambiguous; the web UI reports that ambiguity separately from rhythmic confidence. The first tempo may take at least three seconds when an octave alternative is possible. The web UI's **½× tempo** and **2× tempo** buttons correct the accepted live tempo, including when **Lock tempo for whole song** is enabled. Corrections outside Min BPM / Max BPM are rejected with a message. The chosen octave is retained against subsequent automatic octave changes until the session stops; already scheduled hits are not moved.

When a tempo estimate is near a multiple or fraction of the last stable pulse (about ½, ⅓, ¼, 2×, 3× or 4×, with 15% tolerance), ambiguous alternatives hold the prior pulse. Otherwise, consistent reliable estimates must support an alternative for at least three seconds. While drums are playing, such changes are ignored because microphone bleed can resemble a double-time pulse. With tempo lock disabled, sustained small changes within about 6% are followed gradually after three seconds; larger non-octave changes must persist for about eight seconds, or can re-anchor after a pause. The web UI's **Lock tempo for whole song** switch is on by default and disables automatic tempo changes, including after pauses; stopping the session clears the lock's anchor. During a pause the output fades to 60% after one bar, and after about five bars only the kick plays (also for saved grooves); when playing resumes, the full groove returns immediately. The live view exposes rhythmic confidence while holding the prior pulse.

During playback, press `M` to mute/unmute, `+` or `-` to adjust output level, and `Q` or `Ctrl+C` to stop. The bundled CC0 starter kit's sample sources and licenses are listed below and in `drum_companion/assets/drums/manifest.json`; its kick sample receives a modest 25% base gain boost to balance its perceived level with the other instruments. Automatic grooves use the additional percussion sparingly (folk: rimshot layer and shaker, indie chorus: ride bell). Automatic patterns play only the instruments they indicate; open hi-hat and cymbal hits can be added explicitly in the groove editor. All twelve tracks are available in the groove editor, and grooves saved before the extra tracks existed still load. Only the drums are sent to the selected output; guitar/voice input is not monitored through it.

### Drum sample credits

Many thanks to the Freesound contributors who made these CC0 recordings available. All samples below are released under [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/):

| Drum track(s) | Contributor | Source |
| --- | --- | --- |
| Kick, snare, closed hi-hat, open hi-hat, cymbal, high tom, low tom | johnnydekk | [Fractanimal Acoustic Drum Kit](https://freesound.org/people/johnnydekk/packs/32722/) ([kick](https://freesound.org/people/johnnydekk/sounds/581461/), [snare](https://freesound.org/people/johnnydekk/sounds/581469/), [closed hi-hat](https://freesound.org/people/johnnydekk/sounds/581471/), [open hi-hat](https://freesound.org/people/johnnydekk/sounds/581476/), [cymbal](https://freesound.org/people/johnnydekk/sounds/581472/), [high tom](https://freesound.org/people/johnnydekk/sounds/581465/), [low tom](https://freesound.org/people/johnnydekk/sounds/581467/)) |
| Rimshot, ride bell | johnnydekk | [Rimshot](https://freesound.org/people/johnnydekk/sounds/581456/), [ride bell](https://freesound.org/people/johnnydekk/sounds/581470/) |
| Clap | bastianpusch | [HandClap14.wav](https://freesound.org/people/bastianpusch/sounds/493717/) |
| Shaker | TheCoolManARM2 | [Shaker 1.wav](https://freesound.org/people/TheCoolManARM2/sounds/524889/) |
| Cowbell | Neotone | [Cowbell2.wav](https://freesound.org/people/Neotone/sounds/75339/) |

For same-computer or phone control on a private network, start the local browser panel:

```bash
python main.py --web
```

Open the printed localhost URL on the computer to use the controls directly; the host browser does not need a PIN. To control the app from a phone, open **Settings** (gear icon) in the host browser and scan the QR code (or open the private-network link there) and enter the one-time PIN displayed there. Phone pairing remains separate from the host-browser session. Microphone input, drum output and drum playback are configured in the **Settings** dialog (gear icon next to Quit app); device changes require stopping the session first. The panel does not use a cloud service. Keep it on a trusted private network, allow Python through Windows Defender Firewall only on private networks, and do not forward its port through your router; plain HTTP does not encrypt traffic on the LAN.

If the phone cannot connect, set the computer's Wi-Fi network profile to **Private** and allow Python through Windows Defender Firewall on private networks. Guest Wi-Fi or router client isolation can also prevent devices from reaching each other. Do not allow access on public networks.

### Standalone Windows executable

Build a single `dist\DrumCompanion.exe` (no Python needed on the target PC) with:

```powershell
.\build_exe.ps1
```

Alternatively build a folder variant, which starts faster and is less often flagged by antivirus software than the single-file exe:

```powershell
.\build_exe.ps1 -Mode folder
```

This creates `dist\DrumCompanion\DrumCompanion.exe` plus `dist\DrumCompanion-folder.zip`. Send the ZIP; the recipient extracts it completely and starts `DrumCompanion.exe` inside the extracted folder.

Double-click the exe: it starts the control server without a console window and opens the control page in the default browser (the first start takes a few seconds while it unpacks). Use **Quit app** on the page to close it. Logs go to `%LOCALAPPDATA%\DrumCompanion\app.log`; saved grooves stay in `%LOCALAPPDATA%\DrumCompanion\grooves.json`.

Notes for the recipient: the exe is unsigned, so Windows SmartScreen or antivirus software may warn ("More info" → "Run anyway"). For phone control, allow the app through the Windows Firewall on **Private** networks when asked, and allow microphone access in Windows privacy settings.

### Create and select saved grooves

In the paired browser panel, choose **Edit grooves** to open the step editor. It opens the currently selected saved groove for direct editing. When **Rock**, **Folk**, or **Indie** is selected, it opens a snapshot of the current automatic pattern; saving the snapshot requires a name and creates a separate custom groove without changing automatic playback. The copy places the automatic eighth-note events on every other step of the meter's sixteenth-note grid. Tap a step to toggle that instrument, and use each track's level slider to set its balance. Choose **Save groove** to persist edits; unsaved edits are not applied to the saved version. **Delete groove** removes it after confirmation; if it was the selected playback groove, playback falls back to the last selected automatic style.

Select **Rock**, **Folk**, **Indie**, or a named groove from **Playback groove** in the main view. The three styles generate automatic accompaniment; the last selected automatic style is remembered while a saved groove is selected. A saved groove uses its edited tracks while tempo and activity continue to follow the live input. You can edit and save grooves during live playback: saving the currently selected groove applies its changes to future unscheduled bars, while already scheduled hits keep their timing. Saving a different groove does not change the active selection. **Intensity** scales all custom-groove hits together, each track level sets that instrument's relative level, and **Master level** controls the overall output. Relaxed feel swings eighth-note offbeats in 3/4 and 4/4 saved and automatic grooves.

Use **Preview on host** in the editor to loop the current draft through the computer's selected drum output without starting microphone capture. The preview BPM starts at the most recently detected live tempo, or 100 BPM if no tempo has been detected, and can be adjusted from 30 to 300 BPM. Step and track-level edits made during preview take effect from the next bar; they do not save the groove. Stop the live session before starting a preview, and stop the preview before starting a live session.

The groove library is stored on the host computer at `%LOCALAPPDATA%\DrumCompanion\grooves.json` on Windows. A paired phone edits the same host-local library; grooves are not synchronized to a cloud service.

For a Windows playback smoke test, choose an index from `--list-outputs` and run `python main.py --live --play-drums --output-device <index> --master-level 0.15` while playing a steady guitar pulse. Confirm the drum pattern becomes audible, test `M` and `+`/`-`, then stop with `Q`. If the output device cannot open, an actionable warning is printed and microphone analysis continues without drums.

Start capture with the default input, or select an index from the device list. Stop with `Ctrl+C`:

```bash
python main.py --live
python main.py --live --device 0
```

The live view reports rolling tempo/confidence, combined energy, and a groove-pattern preview. Live samples are held in memory and are not recorded to disk.

For a Windows live-capture smoke check, run `--list-inputs`, select an input index, then start `--live --device <index>`. Confirm timestamped energy/tempo/pattern updates appear and stop with `Ctrl+C`; the app should print a stop confirmation. If Windows blocks microphone access or the device cannot open, the CLI reports the failure instead of showing live measurements.

```bash
python main.py --tempo 96 --style rock --feel tight --intensity 0.8
```

The CLI prints a minimal performance context and a generated groove pattern for solo guitar + voice use.
