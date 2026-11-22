"""Command-line interface and runtime orchestration for Drum Companion."""

from __future__ import annotations

import argparse
import ipaddress
import secrets
import socket
import sys
import webbrowser
from queue import Empty

from drum_companion.audio.analysis import AudioAnalyzer, estimate_performance_context
from drum_companion.audio.groove import GrooveFollower, build_pattern, generate_accompaniment
from drum_companion.audio.input import CaptureError, MicrophoneCapture, list_input_devices
from drum_companion.audio.output import (
    OutputError,
    PlaybackCoordinator,
    SampleOutput,
    list_output_devices,
)
from drum_companion.control import LiveAudioController, LiveSettings
from drum_companion.ui import GrooveDashboard, InteractionPreset
from drum_companion.web import create_control_server


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    """Parse args.

    Args:
        argv (list[str] | None): Command-line arguments; process arguments are
            used when
            omitted.

    Returns:
        argparse.Namespace: The result produced by this operation.
    """
    parser = argparse.ArgumentParser(description="Drum companion scaffold for solo guitar and voice performances.")
    parser.add_argument("--tempo", type=float, default=92.0, help="Detected lead tempo in BPM.")
    parser.add_argument("--voice-energy", type=float, default=0.7, help="Voice intensity from 0.0 to 1.0.")
    parser.add_argument("--guitar-energy", type=float, default=0.8, help="Guitar intensity from 0.0 to 1.0.")
    parser.add_argument("--phrase", type=str, default="verse", help="Lead phrase context e.g. verse or chorus.")
    parser.add_argument("--style", type=str, default="rock", help="Groove style: rock, folk, or indie.")
    parser.add_argument("--feel", type=str, default="tight", help="Groove feel: tight or relaxed.")
    parser.add_argument("--time-signature", choices=("3/4", "4/4", "6/8"), default="4/4",
                        help="Time signature; 6/8 tempo counts dotted quarter notes.")
    parser.add_argument("--intensity", type=float, default=0.8, help="Accompaniment energy from 0.0 to 1.0.")
    parser.add_argument(
        "--onset-timeout-bars",
        type=int,
        choices=(0, 1, 2, 4),
        default=1,
        help="Bars without detected onsets before the groove begins its stop transition.",
    )
    parser.add_argument(
        "--min-tempo",
        type=int,
        default=40,
        help="Lowest BPM the tempo analysis reports (30-300, default: 40).",
    )
    parser.add_argument(
        "--max-tempo",
        type=int,
        default=140,
        help="Highest BPM the tempo analysis reports (must be at least twice --min-tempo, default: 140).",
    )
    parser.add_argument("--interactive", action="store_true", help="Enter a small terminal interaction loop for tuning the groove.")
    parser.add_argument("--list-inputs", action="store_true", help="List available microphone input devices.")
    parser.add_argument("--list-outputs", action="store_true", help="List available drum playback devices.")
    parser.add_argument("--live", action="store_true", help="Start live microphone analysis; press Ctrl+C to stop.")
    parser.add_argument("--web", action="store_true", help="Start the local browser control page for this computer and private network.")
    parser.add_argument("--web-port", type=int, default=8765, help="Port for the local browser control page (default: 8765).")
    parser.add_argument("--open-browser", action="store_true", help="With --web, open the control page in the default browser.")
    parser.add_argument("--play-drums", action="store_true", help="Render the groove to an audio output while using --live.")
    parser.add_argument("--output-device", type=int, help="Output device index shown by --list-outputs.")
    parser.add_argument("--master-level", type=float, default=0.75, help="Drum output level from 0.0 to 1.0.")
    parser.add_argument("--device", type=int, help="Input device index shown by --list-inputs.")
    return parser.parse_args(argv)


def run_interactive() -> int:
    """Run interactive.

    Returns:
        int: The result produced by this operation.
    """
    while True:
        phrase = input("Phrase (verse/chorus/bridge) [verse]: ") or "verse"
        style = input("Style (rock/folk/indie) [rock]: ") or "rock"
        feel = input("Feel (tight/relaxed) [tight]: ") or "tight"
        intensity = input("Intensity (0.0-1.0) [0.8]: ") or "0.8"

        preset = InteractionPreset.from_input(phrase, style, feel, intensity)
        dashboard = GrooveDashboard(tempo=92.0, **preset.__dict__)
        print()
        print(dashboard.render())

        again = input("Adjust again? [y/N]: ").strip().lower()
        if again not in {"y", "yes"}:
            break
    return 0


def apply_playback_key(key: str, output: SampleOutput) -> bool:
    """Apply one live console key; return True when playback should stop.

    Args:
        key (str): Control key or mapping key to process.
        output (SampleOutput): Audio output instance or destination.

    Returns:
        bool: The result produced by this operation.
    """
    normalized = key.lower()
    if normalized == "m":
        output.set_muted(not output.is_muted)
        print("\nDrum output muted." if output.is_muted else "\nDrum output unmuted.")
    elif normalized in {"+", "="}:
        output.set_master_level(min(1.0, output.master_level + 0.1))
        print(f"\nDrum output level: {output.master_level:.1f}")
    elif normalized == "-":
        output.set_master_level(max(0.0, output.master_level - 0.1))
        print(f"\nDrum output level: {output.master_level:.1f}")
    elif normalized == "q":
        return True
    return False


def poll_playback_controls(output: SampleOutput) -> bool:
    """Poll playback controls.

    Args:
        output (SampleOutput): Audio output instance or destination.

    Returns:
        bool: The result produced by this operation.
    """
    try:
        import msvcrt
    except ImportError:
        return False

    stop_requested = False
    while msvcrt.kbhit():
        key = msvcrt.getwch()
        if key in {"\x00", "\xe0"}:
            msvcrt.getwch()
            continue
        stop_requested = apply_playback_key(key, output) or stop_requested
    return stop_requested


def run_live(
    device: int | None = None,
    style: str = "rock",
    feel: str = "tight",
    intensity: float = 0.8,
    phrase: str = "verse",
    play_drums: bool = False,
    output_device: int | None = None,
    master_level: float = 0.75,
    onset_timeout_bars: int = 1,
    min_tempo_bpm: int = 40,
    max_tempo_bpm: int = 140,
    time_signature: str = "4/4",
) -> int:
    """Run live.

    Args:
        device (int | None): Audio device index or selected device.
        style (str): Drum-groove style name.
        feel (str): Timing feel used for the groove.
        intensity (float): Normalized groove intensity between zero and one.
        phrase (str): Musical phrase or section name.
        play_drums (bool): Whether drum playback is enabled.
        output_device (int | None): Audio output device to use.
        master_level (float): Overall output level.
        onset_timeout_bars (int): Number of bars allowed without an onset before
            timing out.
        min_tempo_bpm (int): Minimum accepted tempo in beats per minute.
        max_tempo_bpm (int): Maximum accepted tempo in beats per minute.

    Returns:
        int: The result produced by this operation.
    """
    capture = MicrophoneCapture(device=device)
    analyzer: AudioAnalyzer | None = None
    follower = GrooveFollower(
        style=style,
        feel=feel,
        intensity=intensity,
        phrase=phrase,
        onset_timeout_bars=onset_timeout_bars,
        lock_pulse_octave=play_drums,
        time_signature=time_signature,
    )
    output = SampleOutput(device=output_device) if play_drums else None
    coordinator = PlaybackCoordinator(output) if output is not None else None
    try:
        if output is not None:
            output.set_master_level(master_level)
            try:
                output.start()
            except OutputError as exc:
                print(f"Drum output unavailable; continuing with analysis only: {exc}", file=sys.stderr)
                output = None
                coordinator = None
        capture.start()
        mode = "Live audio analysis and drum playback" if output is not None else "Live audio analysis"
        print(f"{mode} started. Press Ctrl+C to stop.")
        if output is not None:
            print("Playback keys: M mute/unmute, +/- master level, Q stop.")
        while True:
            if output is not None and poll_playback_controls(output):
                print("\nLive drum playback stopped.")
                return 0
            try:
                block = capture.read(timeout=1.0)
            except Empty:
                continue
            if analyzer is None:
                analyzer = AudioAnalyzer(
                    block.sample_rate,
                    min_tempo_bpm=min_tempo_bpm,
                    max_tempo_bpm=max_tempo_bpm,
                    time_signature=time_signature,
                )
            observation = analyzer.process_block(block)
            if observation is None:
                continue

            decision = follower.update(observation)
            if coordinator is not None:
                coordinator.update(decision, observation=observation)
            tempo = f"{decision.tempo_bpm:.1f} BPM" if decision.tempo_bpm else "-- BPM"
            state = "holding last tempo" if decision.holding_stable_tempo else "tracking"
            if not decision.signal_active:
                state = "pause/no signal"
            elif observation.compound_pulse_ambiguous:
                state += ", 6/8 beat grouping uncertain"
            elif observation.tempo_octave_ambiguous:
                state += ", half/double tempo ambiguous"
            pattern = " ".join(decision.pattern)
            print(
                f"t={observation.timestamp_seconds:6.1f}s | {tempo} "
                f"(confidence {decision.tempo_confidence:.2f}) | "
                f"energy {observation.combined_energy:.3f} | "
                f"intensity {decision.effective_intensity:.2f} | {state} | {pattern}"
            )
    except KeyboardInterrupt:
        print("\nLive microphone capture stopped.")
        return 0
    except (CaptureError, OutputError, OSError, ValueError) as exc:
        print(f"Unable to start live audio: {exc}", file=sys.stderr)
        return 1
    finally:
        capture.stop()
        if output is not None:
            output.stop()


def _check_tempo_range(args: argparse.Namespace) -> None:
    """Handle check tempo range.

    Args:
        args (argparse.Namespace): Parsed command-line arguments for the requested
            operation.

    Returns:
        None: No value is returned.
    """
    if not 30 <= args.min_tempo <= 300 or not 30 <= args.max_tempo <= 300:
        raise SystemExit("--min-tempo and --max-tempo must be between 30 and 300")
    if args.max_tempo < 2 * args.min_tempo:
        raise SystemExit("--max-tempo must be at least twice --min-tempo")


def run_web(args: argparse.Namespace) -> int:
    """Run web.

    Args:
        args (argparse.Namespace): Parsed command-line arguments for the requested
            operation.

    Returns:
        int: The result produced by this operation.
    """
    _check_tempo_range(args)
    if args.web_port < 1 or args.web_port > 65535:
        raise SystemExit("--web-port must be between 1 and 65535")
    if args.master_level < 0.0 or args.master_level > 1.0:
        raise SystemExit("--master-level must be between 0.0 and 1.0")

    settings = LiveSettings(
        input_device=args.device,
        output_device=args.output_device,
        style=args.style,
        feel=args.feel,
        phrase=args.phrase,
        intensity=args.intensity,
        master_level=args.master_level,
        onset_timeout_bars=args.onset_timeout_bars,
        min_tempo_bpm=args.min_tempo,
        max_tempo_bpm=args.max_tempo,
        time_signature=args.time_signature,
    )
    controller = LiveAudioController(settings)
    pairing_pin = f"{secrets.randbelow(1_000_000):06d}"
    addresses = _private_network_addresses()
    phone_address = _preferred_private_address(addresses)
    phone_url = ""
    if phone_address is not None:
        phone_url = f"http://{phone_address}:{args.web_port}/"
    try:
        server = create_control_server(
            controller,
            pairing_pin,
            port=args.web_port,
            phone_url=phone_url,
        )
    except OSError:
        if not args.open_browser:
            raise
        # Another instance already owns the port; just show its page.
        webbrowser.open(f"http://127.0.0.1:{args.web_port}/")
        return 0
    port = server.server_address[1]
    if args.open_browser:
        webbrowser.open(f"http://127.0.0.1:{port}/")
    print(f"Drum Companion controls: http://127.0.0.1:{port}")
    if phone_address is not None:
        print(f"Phone QR/link: http://{phone_address}:{port}/")
    for address in addresses:
        if address != phone_address:
            print(f"Other network address: http://{address}:{port}")
    print(f"One-time pairing PIN: {pairing_pin}")
    print("If your phone cannot connect, allow Python on a Private network and check that Wi-Fi client isolation is disabled.")
    print("Press Ctrl+C to stop the control server.")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.invalidate_sessions()
        server.server_close()
        controller.stop()
    return 0


def _private_network_addresses() -> list[str]:
    """Handle private network addresses.

    Returns:
        list[str]: The result produced by this operation.
    """
    try:
        addresses = socket.gethostbyname_ex(socket.gethostname())[2]
    except OSError:
        return []
    return sorted(
        {
            address
            for address in addresses
            if ipaddress.ip_address(address).is_private and not ipaddress.ip_address(address).is_loopback
        }
    )


def _preferred_private_address(addresses: list[str]) -> str | None:
    """Handle preferred private address.

    Args:
        addresses (list[str]): Network addresses to inspect.

    Returns:
        str | None: The result produced by this operation.
    """
    if not addresses:
        return None
    probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        probe.connect(("192.0.2.1", 9))
        routed_address = probe.getsockname()[0]
    except OSError:
        routed_address = None
    finally:
        probe.close()
    if routed_address in addresses:
        return routed_address
    return addresses[0]


def run_cli(argv: list[str] | None = None) -> int:
    """Run cli.

    Args:
        argv (list[str] | None): Command-line arguments; process arguments are
            used when
            omitted.

    Returns:
        int: The result produced by this operation.
    """
    args = parse_args(argv)
    if args.list_inputs:
        devices = list_input_devices()
        if not devices:
            print("No microphone input devices found.")
            return 0
        for device in devices:
            print(f"{device.index}: {device.name} ({device.channels} input channel(s), {device.sample_rate} Hz)")
        return 0
    if args.list_outputs:
        devices = list_output_devices()
        if not devices:
            print("No audio output devices found.")
            return 0
        for device in devices:
            print(f"{device.index}: {device.name} ({device.channels} output channel(s), {device.sample_rate} Hz)")
        return 0
    if args.web:
        return run_web(args)
    if args.live:
        _check_tempo_range(args)
        if args.master_level < 0.0 or args.master_level > 1.0:
            raise SystemExit("--master-level must be between 0.0 and 1.0")
        return run_live(
            args.device,
            args.style,
            args.feel,
            args.intensity,
            args.phrase,
            args.play_drums,
            args.output_device,
            args.master_level,
            args.onset_timeout_bars,
            args.min_tempo,
            args.max_tempo,
            args.time_signature,
        )
    if args.play_drums or args.output_device is not None:
        raise SystemExit("--play-drums and --output-device require --live")
    if args.interactive:
        return run_interactive()

    context = estimate_performance_context(
        tempo_hint=args.tempo,
        voice_energy=args.voice_energy,
        guitar_energy=args.guitar_energy,
        phrase=args.phrase,
    )
    groove = build_pattern(args.style, args.feel, args.intensity, time_signature=args.time_signature)
    accompaniment = generate_accompaniment(args.phrase, args.style, args.feel, args.intensity, args.time_signature)

    print("Drum companion context")
    print(f"- Tempo: {context.tempo_bpm:.1f} BPM")
    print(f"- Phrase: {context.phrase}")
    print(f"- Confidence: {context.confidence:.2f}")
    print(f"- Suggested style: {args.style} / {args.feel}")
    print("- Groove pattern:", " ".join(groove[:8]))
    print("- Accompaniment preview:", " ".join(accompaniment[:8]))
    return 0
