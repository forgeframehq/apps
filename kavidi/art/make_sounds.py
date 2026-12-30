"""Makes every sound in the game from scratch (no samples): python3 art/make_sounds.py"""
import os
import subprocess
import tempfile

import numpy as np

SR = 44100
OUT = "app/assets/sfx"
os.makedirs(OUT, exist_ok=True)
rng = np.random.default_rng(11)


def t(sec):
    return np.arange(int(SR * sec)) / SR


def modes(sec, parts):
    """Struck object: [(hz, decay seconds, level)...]."""
    x = t(sec)
    return sum(a * np.sin(2 * np.pi * f * x + rng.random() * 6) * np.exp(-x / d) for f, d, a in parts)


def noise(sec, lo, hi):
    n = int(SR * sec)
    s = np.fft.rfft(rng.normal(0, 1, n))
    f = np.fft.rfftfreq(n, 1 / SR)
    s *= np.exp(-((np.log(np.maximum(f, 1)) - np.log((lo * hi) ** .5)) / (np.log(hi / lo) / 2)) ** 2)
    y = np.fft.irfft(s, n)
    return y / np.abs(y).max()


def at(buf, sec, s, gain=1.0):
    i = int(sec * SR)
    n = min(len(s), len(buf) - i)
    buf[i:i + n] += s[:n] * gain


def save(name, y, peak=0.8):
    y = y / np.abs(y).max() * peak
    n = min(len(y) // 4, int(SR * .015))
    y[-n:] *= np.linspace(1, 0, n)
    pcm = (np.clip(y, -1, 1) * 32767).astype("<i2").tobytes()
    with tempfile.NamedTemporaryFile(suffix=".raw") as f:
        f.write(pcm)
        f.flush()
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "s16le", "-ar", str(SR), "-ac", "1", "-i", f.name,
                        "-c:a", "libvorbis", "-q:a", "5", f"{OUT}/{name}.ogg"], check=True)


def shell_on_wood(p):
    """A hard little porcelain click with the tray's hollow knock under it."""
    y = modes(.22, [(2900 * p, .012, .8), (4700 * p, .008, .55), (6900 * p, .005, .35),
                    (310 * p, .040, .9), (520 * p, .028, .6), (840 * p, .018, .35)])
    y[:int(SR * .012)] += noise(.012, 1500, 9000) * np.linspace(1, 0, int(SR * .012)) * .9
    return y


def shell_on_shell(p):
    y = modes(.12, [(3600 * p, .014, 1), (5900 * p, .010, .7), (8300 * p, .006, .4), (1900 * p, .010, .3)])
    y[:int(SR * .005)] += noise(.005, 3000, 12000)[:int(SR * .005)] * .8
    return y


for i, p in enumerate((.90, 1.0, 1.09, 1.18)):
    save(f"wood_{i}", shell_on_wood(p))
for i, p in enumerate((.92, 1.04, 1.15)):
    save(f"shell_{i}", shell_on_shell(p), .6)

y = np.zeros(int(SR * .6))                              # shells rattling in cupped hands, loops
for k in range(15):
    at(y, k * .04 + rng.uniform(-.008, .008) + .01, shell_on_shell(rng.uniform(.75, 1.05)) * np.exp(-t(.12) / .03), rng.uniform(.4, 1))
save("rattle", y, .5)

y = noise(.32, 300, 2400) * np.sin(np.linspace(0, np.pi, int(SR * .32))) ** 2
save("whoosh", y, .28)

for i, f in enumerate((1.0, 1.06, 1.12)):               # a lacquered piece set down on the board
    y = modes(.16, [(420 * f, .030, 1), (980 * f, .018, .6), (1750 * f, .010, .35)])
    y[:int(SR * .006)] += noise(.006, 800, 6000) * .5
    save(f"step_{i}", y, .55)


def bell(f, sec=1.6):
    return modes(sec, [(f, .55, 1), (f * 2.01, .38, .55), (f * 2.98, .25, .4), (f * 4.17, .15, .28), (f * 5.43, .09, .2)])


def drum(f, sec=.5):
    x = t(sec)
    y = np.sin(2 * np.pi * (f * x + f * .35 * .03 * (1 - np.exp(-x / .03)))) * np.exp(-x / .14)
    y[:int(SR * .01)] += noise(.01, 400, 4000) * .5
    return y


y = np.zeros(int(SR * .45))                             # coming onto the board
at(y, 0, bell(784, .45), .7); at(y, .07, bell(1175, .38), .6)
save("enter", y, .45)

y = np.zeros(int(SR * 1.1))                             # capture: heavy knock, drum, falling ring
at(y, 0, drum(82, .6), 1.3); at(y, 0, shell_on_wood(.62), .9); at(y, .09, drum(118, .4), .8)
for k, f in enumerate((1318, 1046, 784, 587)):
    at(y, .10 + k * .065, bell(f, .6), .22)
save("capture", y, .95)

y = np.zeros(int(SR * 1.9))                             # one piece HOME
for k, f in enumerate((587, 740, 880, 1175)):
    at(y, k * .09, bell(f, 1.5), .5)
save("home", y, .6)

y = np.zeros(int(SR * 1.3))                             # a 4 or an 8
for k in range(9):
    at(y, k * .045, bell(880 * 2 ** ([0, 2, 4, 7, 9, 12, 14, 16, 19][k] / 12), .8), .3 + k * .03)
save("golden", y, .5)

y = np.zeros(int(SR * 4.2))                             # winning: dhol pattern under rising bells
for b, f, g in ((0, 82, 1), (.18, 150, .6), (.36, 150, .6), (.54, 82, 1), (.72, 150, .6), (.90, 82, 1), (1.08, 150, .7),
                (1.17, 150, .7), (1.26, 150, .8), (1.44, 82, 1.3), (1.80, 82, 1.3), (1.89, 150, .8), (2.16, 82, 1.5)):
    at(y, b, drum(f), g * .8)
for k, n in enumerate((0, 4, 7, 12, 7, 12, 16, 19, 24)):
    at(y, k * .24, bell(587 * 2 ** (n / 12), 1.9), .3)
save("win", y, .8)

save("tap", modes(.09, [(900, .012, 1), (1900, .007, .5)]), .35)
save("nope", modes(.25, [(196, .06, 1), (247, .04, .5)]), .45)
