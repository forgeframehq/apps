"""Synthesises every sound in the game (nothing sampled). Usage: python make_sounds.py <game/sound dir>"""
import sys, wave
import numpy as np
from scipy.signal import butter, sosfilt, fftconvolve
R = 32000; out = sys.argv[1]; r = np.random.default_rng(11)
def band(x, lo, hi, o=2): return sosfilt(butter(o, [lo, hi], 'band', fs=R, output='sos'), x)
def t(s): return np.arange(int(R * s)) / R
def save(name, x, peak=.9):
    x = x / (np.abs(x).max() + 1e-9) * peak; f = min(len(x), 200); x[-f:] *= np.linspace(1, 0, f)
    with wave.open(f'{out}/{name}.wav', 'wb') as w: w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes((x * 32767).astype('<i2').tobytes())
def modes(T, fs, ds, amps): return sum(a * np.sin(2 * np.pi * f * T + i) * np.exp(-T / d) for i, (f, d, a) in enumerate(zip(fs, ds, amps)))
def room(x, s=.5, wet=.18):
    n = int(R * s); ir = r.standard_normal(n) * np.exp(-np.arange(n) / R / (s / 5)); ir = band(ir, 200, 5000); ir /= np.sqrt((ir ** 2).sum())
    return np.concatenate([x, np.zeros(n)])[:len(x) + n - 1] + wet * fftconvolve(x, ir)
T = t(.35); hit = r.standard_normal(len(T)) * np.exp(-T / .0025)
save('bat_sweet', room(modes(T, (410, 980, 1730, 2650), (.045, .028, .014, .008), (1, .9, .6, .35)) + band(hit, 800, 7000) * 1.2, .9, .22))
save('bat_ok', room(modes(T, (300, 760, 1400), (.035, .018, .010), (1, .7, .4)) + band(hit, 500, 5000), .5, .12))
save('edge', room(modes(T, (1900, 3100, 4300), (.010, .007, .004), (1, .7, .4)) + band(hit, 2000, 9000), .4, .12))
save('pad', modes(T, (120, 210), (.04, .02), (1, .5)) + band(r.standard_normal(len(T)) * np.exp(-T / .012), 200, 1500) * .7)
save('bounce', modes(T, (95, 170), (.03, .018), (1, .5)) + band(r.standard_normal(len(T)) * np.exp(-T / .006), 300, 2600) * .5, .7)
T = t(.9); x = np.zeros(len(T))
for k, d in enumerate((0, .012, .05, .13, .21, .34)):
    i = int(d * R); L = len(T) - i; q = T[:L]; x[i:] += (.8 ** k) * (modes(q, (720 + 90 * k, 1650 + 130 * k, 2900), (.05, .03, .015), (1, .8, .5)) + band(r.standard_normal(L) * np.exp(-q / .003), 900, 8000))
save('stumps', room(x, .5, .15))
T = t(.32); save('swish', band(r.standard_normal(len(T)), 500, 2600) * np.exp(-((T - .13) / .05) ** 2), .5)
T = t(.08); save('tick', modes(T, (900, 1350), (.012, .008), (1, .5)), .5)
def crowd(s, voices, pitch, rise, seed):
    """many sung vowels plus breath noise"""
    q = np.random.default_rng(seed); T = t(s); x = np.zeros(len(T))
    for _ in range(voices):
        f = q.uniform(*pitch) * (1 + .03 * np.sin(2 * np.pi * q.uniform(3, 6) * T + q.uniform(0, 6)) + rise * T / s * q.uniform(.5, 1.5)); ph = 2 * np.pi * np.cumsum(f) / R + q.uniform(0, 6)
        saw = 2 * ((ph / (2 * np.pi)) % 1) - 1; x += saw * q.uniform(.3, 1) * np.clip((T - q.uniform(0, .25)) / .15, 0, 1)
    v = band(x, 550, 1050) + .6 * band(x, 1150, 1700) + .22 * band(x, 2300, 3200)
    n = r.standard_normal(len(T)); return v / v.std() + .9 * band(n, 500, 3800) / band(n, 500, 3800).std()
s = 4.6; T = t(s); save('roar', crowd(s, 90, (150, 420), .12, 1) * np.minimum(1, T / .25) * np.exp(-np.maximum(0, T - 1.6) / 1.1))
s = 2.4; T = t(s); save('ooh', crowd(s, 60, (140, 300), -.22, 2) * np.minimum(1, T / .2) * np.exp(-np.maximum(0, T - .5) / .5), .7)
s = 3.0; T = t(s); x = np.zeros(len(T))
for _ in range(1500):
    d = r.uniform(0, 2.2) + r.exponential(.15); i = int(d * R)
    if i < len(T) - 700: x[i:i + 600] += r.standard_normal(600) * np.exp(-np.arange(600) / r.uniform(60, 140)) * r.uniform(.2, 1)
save('clap', band(x, 700, 4500) * np.exp(-np.maximum(0, T - 1.2) / .7), .7)
s = 9; f = int(R * 1.0); T = t(s + 1); n = r.standard_normal(len(T)); x = band(n, 250, 1300) + .5 * band(crowd(s + 1, 40, (110, 260), 0, 5), 250, 1200) * .4
x *= 1 + .25 * np.sin(2 * np.pi * T / 4.5); x[:f] = x[:f] * np.linspace(0, 1, f) + x[-f:] * np.linspace(1, 0, f); save('murmur', x[:-f], .5)
