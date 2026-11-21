#!/usr/bin/env python3
"""Issue #646 (A3): the contact-math golden values, computed independently of the Java kernel.

Exact rational arithmetic (fractions.Fraction) for every value that has a closed form, so the table below is not
the kernel's own doubles printed back. ContactMathGoldenTest pins the same numbers; this script is the second,
independent derivation the issue asks for, plus simple analytic cases worked by hand.

Usage: python3 scripts/collision-contact-golden.py    (exits 1 on any mismatch)
"""
from fractions import Fraction as F
import math
import sys

ENDEAVOUR = F(2_499_300)
TEMPEST = F(251_000_000)

failures = []


def check(label, value, expected, tolerance):
    ok = abs(float(value) - expected) <= tolerance
    print(f"{'ok  ' if ok else 'FAIL'} {label}: {float(value):.6f} (expected {expected} +/- {tolerance})")
    if not ok:
        failures.append(label)


def reduced(a, b):
    return a * b / (a + b)


mu = reduced(ENDEAVOUR, TEMPEST)
check("reduced mass, kg", mu, 2_474_658.904, 0.0005)

for speed, gigajoules, half in [(10, 0.1237, 0.00005), (30, 1.1136, 0.00005), (100, 12.373, 0.0005),
                                (300, 111.36, 0.005), (1000, 1237.33, 0.005)]:
    check(f"head-on normal energy at {speed} m/s, GJ", mu * speed * speed / 2 / 10**9, gigajoules, half)

check("perfectly inelastic common speed, 1,000 m/s into a stationary Tempest, m/s",
      ENDEAVOUR * 1000 / (ENDEAVOUR + TEMPEST), 9.8592, 0.00005)

for speed, joules, half in [(5, 31.24e6, 0.005e6), (10, 124.97e6, 0.005e6), (30, 1.125e9, 0.0005e9),
                            (100, 12.4965e9, 0.00005e9), (1000, 1.24965e12, 0.000005e12)]:
    check(f"Endeavour onto rigid ground at {speed} m/s, J", ENDEAVOUR * speed * speed / 2, joules, half)

for degrees, fraction in [(0, 1), (30, 0.75), (60, 0.25), (90, 0)]:
    check(f"normal energy fraction at {degrees} degrees", math.cos(math.radians(degrees)) ** 2, fraction, 1e-12)

check("60 degrees at 1,000 m/s, normal speed", 1000 * math.cos(math.radians(60)), 500, 1e-9)
check("60 degrees at 1,000 m/s, tangential speed", 1000 * math.sin(math.radians(60)), 866, 0.5)
check("10x speed, normal energy ratio", (mu * 100**2) / (mu * 10**2), 100, 0)

# Hand case 1: a stationary centre of mass still closes. m = 2 kg, Izz = 1/2, omega = (0, 0, 2) rad/s, contact
# r = (0, 1, 0), wall normal n = (1, 0, 0). omega x r = (-2, 0, 0): u = 2 m/s. r x n = (0, 0, -1): compliance 1/Izz = 2.
# 1/m_eff = 1/2 + 2, so m_eff = 2/5 kg, E_n = 1/2 * 2/5 * 4 = 4/5 J, J_n (e = 0) = 4/5 N s.
m_eff = 1 / (F(1, 2) + 2)
check("spinning tip, effective mass, kg", m_eff, 0.4, 0)
check("spinning tip, available energy, J", m_eff * 4 / 2, 0.8, 0)

# Hand case 2: off-axis struck body. m = 1,000 kg, Izz = 2,000, v = 10 m/s east, r = (1, 4, 0), n = west.
# r x n = (0, 0, 4): compliance 16/2,000. m_eff = 1/(1/1,000 + 16/2,000) = 1,000/9.
m_eff = 1 / (F(1, 1000) + F(16, 2000))
check("off-axis effective mass, kg", m_eff, 1000 / 9, 1e-9)

# Hand case 3: e = 1 dissipates nothing, e = 0 everything; the identity holds exactly in rationals.
for e in [F(0), F(1, 3), F(1, 2), F(1)]:
    available = mu * 100 / 2
    rebound = e * e * available
    lost = available * (1 - e * e)
    check(f"identity at e = {e}: available - rebound - lost", available - rebound - lost, 0, 0)

# Hand case 4: momentum. Inelastic at 1,000 m/s: J = mu u; both ships end at J/m_Tempest = 1,000 - J/m_Endeavour.
impulse = mu * 1000
check("inelastic: Endeavour after minus Tempest after, m/s", (1000 - impulse / ENDEAVOUR) - impulse / TEMPEST, 0, 0)

if failures:
    print(f"{len(failures)} golden value(s) disagree")
    sys.exit(1)
print("all golden values agree")
