"""Makes the sounds of the app. Only the standard library, and the same bytes every time.

    python android/ring/tones/make_tones.py

Low square wave around 520 Hz: the one that woke the most people in the studies quoted in
docs/investigacion/01-producto.md (2.1). It is built adding its harmonics, because a small speaker barely plays
520 Hz and the ear rebuilds the low note from them. The pauses keep the ear from getting used to it.
"""

import math
import struct
import wave
from pathlib import Path

RATE = 22_050
OUT = Path(__file__).parent.parent / "src/main/res/raw"

# (frequency in Hz or 0 for silence, seconds). Not the 3 pulses of a fire alarm, so that nobody runs out.
WAKE = [
    (520, 0.34), (0, 0.12), (520, 0.34), (0, 0.40),
    (415, 0.34), (0, 0.12), (520, 0.70), (0, 0.94),
] * 2
ASK = [(415, 0.16), (0, 0.10), (520, 0.22), (0, 0.10)]

# To choose from. The same family: low notes with harmonics, and pauses.
RISE = [(330, 0.26), (0, 0.06), (415, 0.26), (0, 0.06), (494, 0.26), (0, 0.06), (587, 0.60), (0, 0.84)] * 2
PULSE = ([(440, 0.13), (0, 0.09)] * 4 + [(0, 0.52)]) * 3
BELLS = [(523, 1.10), (415, 1.10), (494, 1.10), (330, 1.70)]


def square(freq: float, t: float) -> float:
    """Odd harmonics up to 6 kHz: a square wave without the ones that would fold back as noise."""
    total, n = 0.0, 1
    while freq * n < 6_000:
        total += math.sin(2 * math.pi * freq * n * t) / n
        n += 2
    return total


def render(notes, peak):
    samples = []
    for freq, seconds in notes:
        count = round(seconds * RATE)
        fade = round(0.008 * RATE)  # Without it each note starts and ends with a click.
        for i in range(count):
            edge = min(1.0, i / fade, (count - 1 - i) / fade)
            samples.append(square(freq, i / RATE) * edge if freq else 0.0)
    top = max(abs(s) for s in samples)
    return [round(s / top * peak * 32_767) for s in samples]


def bells(notes, peak):
    """Struck notes that fade, with the partials of a small bell."""
    samples = []
    for freq, seconds in notes:
        for i in range(round(seconds * RATE)):
            t = i / RATE
            strike = min(1.0, t / 0.004)
            samples.append(strike * sum(
                a * math.exp(-t * d) * math.sin(2 * math.pi * freq * k * t)
                for k, a, d in ((1, 1.0, 2.6), (2, 0.7, 3.4), (3, 0.45, 5.0), (4.2, 0.25, 7.5), (5.4, 0.12, 10.0))
            ))
    # The loop must not click where it starts over.
    fade = round(0.02 * RATE)
    for i in range(fade):
        samples[-1 - i] *= i / fade
    top = max(abs(s) for s in samples)
    return [round(s / top * peak * 32_767) for s in samples]


def save(name, samples):
    with wave.open(str(OUT / name), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(RATE)
        out.writeframes(struct.pack(f"<{len(samples)}h", *samples))


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    save("wake_tone.wav", render(WAKE, 0.89))
    save("ask_tone.wav", render(ASK, 0.45))
    save("rise_tone.wav", render(RISE, 0.89))
    save("pulse_tone.wav", render(PULSE, 0.89))
    save("bells_tone.wav", bells(BELLS, 0.89))
