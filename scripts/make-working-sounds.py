"""
Generates the two looping "working" sounds in app/src/main/res/raw:

  loading_document.ogg  soft marimba-like pulse, 2.2 s cycle, four varied cycles per file
  preparing_speech.ogg  quiet two-note breath with a rest, 1.25 s cycle, low-passed at 2.6 kHz

Both are mono OGG Vorbis and loop seamlessly: every note's tail is wrapped around the end of
the buffer and filtering is done circularly (FFT), so the last sample leads straight into the
first. There is no leading or trailing silence.

To swap in other sounds, replace the two files with mono, loop-ready OGG files of the same names
(peaks around -12 to -18 dBFS). The playback side is app.murmur.playback.WorkingSounds.

Needs numpy and soundfile:  python -m pip install numpy soundfile
Run from the repo root:     python scripts/make-working-sounds.py
"""

import os

import numpy as np
import soundfile as sf

RATE = 44_100
OUT = os.path.join("app", "src", "main", "res", "raw")


def db(v):
    return 10 ** (v / 20)


def lowpass(x, cutoff, width):
    """Circular low-pass with a raised-cosine roll-off from cutoff to cutoff + width (Hz)."""
    spec = np.fft.rfft(x)
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    gain = np.clip((cutoff + width - f) / width, 0, 1)
    gain = 0.5 - 0.5 * np.cos(np.pi * gain)
    return np.fft.irfft(spec * gain, len(x))


def highpass(x, cutoff):
    spec = np.fft.rfft(x)
    f = np.fft.rfftfreq(len(x), 1 / RATE)
    spec[f < cutoff] *= (f[f < cutoff] / cutoff) ** 2
    return np.fft.irfft(spec, len(x))


def add_wrapped(buf, start, sound):
    """Adds sound at start, wrapping anything past the end back to the beginning."""
    idx = (np.arange(len(sound)) + start) % len(buf)
    np.add.at(buf, idx, sound)


def normalize(x, peak_db):
    x = x - x.mean()
    return x * (db(peak_db) / np.max(np.abs(x)))


def mallet(freq, velocity, length=2.6):
    """A soft wooden bar: fundamental, the marimba's fourth-harmonic overtone, a short attack."""
    t = np.arange(int(RATE * length)) / RATE
    attack = np.clip(t / 0.006, 0, 1)
    attack = 0.5 - 0.5 * np.cos(np.pi * attack)
    body = np.sin(2 * np.pi * freq * t) * np.exp(-t / 0.55)
    overtone = 0.22 * np.sin(2 * np.pi * freq * 3.93 * t) * np.exp(-t / 0.07)
    knock = 0.05 * np.sin(2 * np.pi * freq * 9.2 * t) * np.exp(-t / 0.015)
    return velocity * attack * (body + overtone + knock)


def loading_document():
    cycle = 2.2
    cycles = 4
    buf = np.zeros(int(RATE * cycle * cycles))
    # G major pentatonic, low-mid register; each cycle a slightly different pair.
    G3, A3, B3, D4, E4 = 196.0, 220.0, 246.94, 293.66, 329.63
    pattern = [
        [(0.00, G3, 1.00), (0.74, D4, 0.55)],
        [(0.00, A3, 0.92), (0.74, E4, 0.50)],
        [(0.00, G3, 1.00), (0.74, B3, 0.52), (1.47, D4, 0.30)],
        [(0.00, D4, 0.80), (0.74, A3, 0.55)],
    ]
    for c, notes in enumerate(pattern):
        for offset, freq, vel in notes:
            add_wrapped(buf, int(RATE * (c * cycle + offset)), mallet(freq, vel))
    # A very faint warm bed so the gaps aren't dead silence; whole cycles of each partial so it loops.
    t = np.arange(len(buf)) / RATE
    total = len(buf) / RATE
    for freq, level in [(98.0, 0.05), (196.0, 0.025)]:
        f = round(freq * total) / total
        buf += level * np.sin(2 * np.pi * f * t) * (0.6 + 0.4 * np.sin(2 * np.pi * t / total))
    buf = lowpass(highpass(buf, 70), 3500, 1500)
    return normalize(buf, -14)


def breath_note(freq, length):
    """A soft swell: slow rise, gentle fall, a touch of second harmonic."""
    n = int(RATE * length)
    t = np.arange(n) / RATE
    env = np.sin(np.pi * np.clip(t / length, 0, 1)) ** 2.2
    tone = np.sin(2 * np.pi * freq * t) + 0.12 * np.sin(2 * np.pi * 2 * freq * t)
    return env * tone


def preparing_speech():
    cycle = 1.25
    cycles = 3
    buf = np.zeros(int(RATE * cycle * cycles))
    rng = np.random.default_rng(7)
    C4, D4, E4, G4 = 261.63, 293.66, 329.63, 392.0
    pairs = [(C4, E4, 1.0), (C4, D4, 0.9), (C4, E4, 0.95)]
    for c, (a, b, vel) in enumerate(pairs):
        start = c * cycle
        add_wrapped(buf, int(RATE * start), vel * breath_note(a, 0.42))
        add_wrapped(buf, int(RATE * (start + 0.28)), 0.7 * vel * breath_note(b, 0.46))
        # Breath: smoothed noise under the notes, swelling with them; the rest (~0.5 s) stays nearly empty.
        n = int(RATE * 0.72)
        noise = np.convolve(rng.standard_normal(n), np.ones(40) / 40, mode="same")
        swell = np.sin(np.pi * np.arange(n) / n) ** 2.5
        add_wrapped(buf, int(RATE * start), 0.35 * vel * noise * swell)
    buf = lowpass(highpass(buf, 120), 2200, 500)  # nothing left above ~2.7 kHz
    # Start the file inside the first swell so neither end is silent (the rest falls mid-file).
    buf = np.roll(buf, -int(RATE * 0.15))
    return normalize(buf, -18)


def main():
    os.makedirs(OUT, exist_ok=True)
    for name, data in [("loading_document", loading_document()), ("preparing_speech", preparing_speech())]:
        path = os.path.join(OUT, name + ".ogg")
        sf.write(path, data.astype(np.float32), RATE, format="OGG", subtype="VORBIS")
        seam = abs(data[-1] - data[0])
        print(f"{path}: {len(data) / RATE:.2f} s, peak {20 * np.log10(np.max(np.abs(data))):.1f} dBFS, seam step {seam:.5f}")


if __name__ == "__main__":
    main()
