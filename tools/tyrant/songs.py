"""The four songs of an Ocean Songster, synthesised: a voice is a buzz of harmonics shaped by the formants of its vowels.

    python tools/tyrant/songs.py        # writes assets/mysteries_above/sounds/tyrant/song_*.ogg (needs numpy and ffmpeg)

A wave of the voice leaves the singer 0.45 s after the start and every second then (`Singing`): the stressed notes stand there.
"""
import pathlib
import subprocess

import numpy as np

RATE = 44100
OUT = pathlib.Path(__file__).parents[2] / "mod/src/client/resources/assets/mysteries_above/sounds/tyrant"
VOWELS = {  # (Hz, width, loudness) of each formant
    "a": [(750, 110, 1.0), (1150, 130, 0.55), (2700, 220, 0.28), (3300, 260, 0.2)],
    "o": [(480, 90, 1.0), (850, 110, 0.5), (2600, 220, 0.16), (3200, 260, 0.12)],
    "u": [(330, 80, 1.0), (720, 100, 0.3), (2500, 220, 0.07), (3200, 260, 0.05)],
    "m": [(260, 80, 1.0), (1000, 200, 0.07), (2200, 300, 0.02), (3000, 300, 0.01)],
}
rng = np.random.default_rng(9)


def blur(sound, window):
    """`np.convolve(..., "same")`, by way of the spectrum: many times faster over a whole song."""
    size = len(sound) + len(window) - 1
    whole = np.fft.irfft(np.fft.rfft(sound, size) * np.fft.rfft(window, size), size)
    start = (len(window) - 1) // 2
    return whole[start:start + len(sound)]


def hz(note):
    return 440.0 * 2 ** ((note - 69) / 12)


def curve(points, n, smooth=0.05):
    """Steps through (second, value), slid into one another."""
    t = np.arange(n) / RATE
    at, value = zip(*points)
    line = np.array(value, float)[np.clip(np.searchsorted(at, t, side="right") - 1, 0, len(at) - 1)]
    k = max(3, int(smooth * RATE) | 1)
    window = np.hanning(k)
    return blur(np.pad(line, k // 2, mode="edge"), window / window.sum())[k // 2:k // 2 + n]


def voice(long, notes, vowels, loud, vibrato=0.25, slide=0.09, rough=0.0, harmonics=36):
    n = int(long * RATE)
    t = np.arange(n) / RATE
    pitch = curve(notes, n, slide)
    wander = blur(rng.normal(size=n), np.ones(4000) / 4000) * 5
    f = hz(pitch + vibrato * np.sin(2 * np.pi * 5.3 * t + 0.6 * np.sin(2 * np.pi * 0.4 * t)) + wander * 0.3)
    if rough:
        f *= 1 + rough * blur(rng.normal(size=n), np.ones(60) / 60) * 0.6
    phase = 2 * np.pi * np.cumsum(f) / RATE
    shares = {v: curve([(s, 1.0 if v == w else 0.0) for s, w in vowels], n, 0.16) for v in {w for _, w in vowels}}
    out = np.zeros(n)
    for h in range(1, harmonics + 1):
        fh = f * h
        gain = sum(share * sum(a / (1 + ((fh - c) / w) ** 2) for c, w, a in VOWELS[v]) for v, share in shares.items())
        out += gain * np.sin(phase * h) / h ** 0.55 * (fh < 9000)
    breath = blur(rng.normal(size=n), [1, -0.9]) * 0.012
    return (out + breath) * curve(loud, n, 0.14)


def hall(sound, seconds, much):
    """The room it rings in: noise that dies away."""
    n = int(seconds * RATE)
    tail = rng.normal(size=n) * np.exp(-5.5 * np.arange(n) / n)
    tail = blur(tail, np.ones(7) / 7)
    size = len(sound) + n
    wet = np.fft.irfft(np.fft.rfft(sound, size) * np.fft.rfft(tail, size), size)
    return np.pad(sound, (0, n)) + much * wet / np.abs(wet).max() * np.abs(sound).max()


def save(name, sound, long):
    n = int(long * RATE)
    sound = np.pad(sound, (0, max(0, n - len(sound))))[:n]
    sound[-RATE // 3:] *= np.linspace(1, 0, RATE // 3)
    sound[:200] *= np.linspace(0, 1, 200)
    pcm = (sound / np.abs(sound).max() * 0.9 * 32767).astype("<i2").tobytes()
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "s16le", "-ar", str(RATE), "-ac", "1", "-i", "-", "-c:a", "libvorbis", "-q:a", "4",
                    "-map_metadata", "-1", str(OUT / f"{name}.ogg")], input=pcm, check=True)


def charm():
    # A lullaby in D dorian that never quite comes home, over a hum a fifth below.
    line = [(0, 62), (0.45, 69), (1.1, 67), (1.45, 72), (2.2, 71), (2.45, 69), (3.45, 67), (3.95, 65), (4.45, 64), (5.0, 65), (5.45, 69), (6.1, 67), (6.45, 74), (7.2, 72), (7.45, 71), (7.95, 69)]
    vowels = [(0, "u"), (0.45, "a"), (1.45, "o"), (2.45, "a"), (3.45, "u"), (4.45, "o"), (5.45, "a"), (6.45, "a"), (7.45, "o")]
    loud = [(0, 0.0), (0.2, 0.55), (0.45, 1.0), (2.2, 0.75), (2.45, 1.0), (4.2, 0.65), (4.45, 0.95), (6.45, 1.0), (7.9, 0.6), (8.5, 0.0)]
    hum = voice(9, [(0, 50), (2.45, 48), (4.45, 45), (6.45, 50)], [(0, "m")], [(0, 0.0), (0.3, 1.0), (8.3, 0.0)], 0.1, 0.3)
    save("song_charm", hall(voice(9, line, vowels, loud, 0.33, 0.14) + 0.5 * hum, 2.2, 0.5), 10.2)


def discord():
    # Four mouths a hair apart: each slides its own way, and they meet only to scrape on one another.
    out = np.zeros(int(9 * RATE))
    for k, base in enumerate((57, 58, 63.4, 68.7)):
        notes, vowels, loud = [(0, base)], [(0, "a")], [(0, 0.0), (0.1 + 0.1 * k, 0.5)]
        for w in range(8):
            at = 0.45 + w
            notes += [(at, base + rng.choice([-1, 0, 1, 3, 6])), (at + 0.3 + 0.1 * k, base + rng.uniform(-4, 5)), (at + 0.7, base + rng.uniform(-2, 2))]
            vowels += [(at, rng.choice(["a", "o"])), (at + 0.5, rng.choice(["a", "u"]))]
            loud += [(at, 1.0), (at + 0.35, rng.uniform(0.35, 0.9)), (at + 0.7, rng.uniform(0.15, 0.6))]
        out += voice(9, notes, vowels, loud + [(8.45, 0.0)], 0.7, 0.05 + 0.05 * k, rough=0.09)
    out = np.tanh(out / np.abs(out).max() * 2.6)
    save("song_discord", hall(out, 1.1, 0.3), 9.6)


def thunder():
    # A breath drawn in for a second, and all of it let out at once.
    n = int(3.2 * RATE)
    t = np.arange(n) / RATE
    noise = rng.normal(size=n)
    airy = blur(noise, np.hanning(18) / 9) - blur(noise, np.hanning(120) / 60)
    breath = airy * np.clip(t / 0.85, 0, 1) ** 2 * (t < 0.95) * 0.4
    since = np.clip(t - 1.0, 0, None)
    roar = voice(3.2, [(0, 45), (1.0, 50), (1.25, 44), (1.7, 38)], [(0, "a"), (1.4, "o")], [(0, 0.0), (1.0, 1.0), (1.35, 0.7), (1.75, 0.25), (2.3, 0.0)], 0.2, 0.05, rough=0.35, harmonics=60)
    boom = np.sin(2 * np.pi * (62 * since - 9 * since ** 2)) * np.exp(-2.6 * since) * (t >= 1.0)
    crack = blur(noise, np.hanning(40) / 20) * np.exp(-6 * since) * (t >= 1.0)
    save("song_thunder", hall(breath + np.tanh(3 * roar / np.abs(roar).max()) + 1.1 * boom + 0.7 * crack, 1.4, 0.45), 3.6)


def sea():
    # A long call that bends up at its end, and something very big and far off that answers it.
    line = [(0, 52), (0.45, 57), (1.45, 64), (2.2, 66), (2.45, 64), (3.45, 57), (4.45, 59), (5.45, 66), (6.2, 69), (6.45, 64), (7.45, 57)]
    loud = [(0, 0.0), (0.3, 0.8), (0.45, 1.0), (2.45, 0.8), (3.2, 0.0), (4.3, 0.7), (4.45, 1.0), (6.45, 0.8), (7.6, 0.0)]
    call = voice(9, line, [(0, "u"), (1.45, "o"), (2.45, "u"), (4.45, "o"), (5.45, "a"), (6.45, "u")], loud, 0.12, 0.45)
    deep = voice(9, [(0, 33), (2.6, 40), (3.4, 33), (6.6, 42), (7.6, 35)], [(0, "u")], [(0, 0.0), (2.5, 1.0), (3.9, 0.0), (6.5, 1.0), (8.2, 0.0)], 0.05, 0.6)
    save("song_sea", hall(call + 0.9 * deep, 3.4, 0.9), 11.0)


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for song in (charm, discord, thunder, sea):
        song()
