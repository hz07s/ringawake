"""Stretches with sound in what the emulator played: heard.py <file.wav>

Only what the speaker got is recorded, without the pauses in which nothing played, so the times do not match the clock.
Each stretch shows its length, its level and its main frequency, which tells our tone (520 Hz) from any other sound.
"""

import array
import math
import os
import sys

STEP = 0.5  # seconds
QUIET = -60  # dB
JOIN = 4  # A pause of the tone lasts less than these steps.


def tone(samples, rate, freq):
    """Share of the energy at one frequency (Goertzel)."""
    k = 2 * math.cos(2 * math.pi * freq / rate)
    a = b = 0.0
    for s in samples:
        a, b = s + k * a - b, a
    energy = sum(s * s for s in samples) or 1
    return (a * a + b * b - k * a * b) / (energy * len(samples) / 2)


with open(sys.argv[1], "rb") as file:
    head = file.read(44)
    channels, rate = int.from_bytes(head[22:24], "little"), int.from_bytes(head[24:28], "little")
    count = int(rate * STEP)
    found, start, last, level, ours = [], None, 0, -99.0, 0.0
    step = 0
    while chunk := file.read(count * channels * 2):
        left = array.array("h", chunk[: len(chunk) // 2 * 2])[::channels]
        rms = math.sqrt(sum(s * s for s in left) / len(left))
        db = 20 * math.log10(rms / 32768) if rms else -99.0
        if db > QUIET:
            if start is None:
                start, level, ours = step, -99.0, 0.0
            last, level = step, max(level, db)
            ours = max(ours, tone(left, rate, 520), tone(left, rate, 415))
        elif start is not None and step - last > JOIN:
            found.append((start, last, level, ours))
            start = None
        step += 1
    if start is not None:
        found.append((start, last, level, ours))

print(f"{os.path.getsize(sys.argv[1]) // 1024} KB, {step * STEP:.0f} s recorded, {len(found)} stretches with sound")
for start, last, level, ours in found:
    print(f"{start * STEP:7.1f} s  lasts {(last - start + 1) * STEP:5.1f} s  peak {level:4.0f} dB  our tone {ours:4.0%}")
