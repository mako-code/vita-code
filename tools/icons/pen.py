"""The pen the icons are drawn with. It knows the rules of docs/ICONS.md: one line, one kind of corner, cuts with one gap."""
import math, re

STROKE = 1.7
GAP = 2.9        # between the middles of two lines that must not touch
SMOOTH = 1.18    # how far a corner runs into its sides, 1 is a plain circle


class Line:
    """One stroke without lifting the pen, as cubic pieces. A circle and a dot keep their own short form."""
    def __init__(self, segs, closed=False, form=None):
        self.segs, self.closed, self.form = segs, closed, form


def seg(a, b): return (a, None, None, b)
def full(s):
    a, c, d, b = s
    return s if c else (a, lerp(a, b, 1 / 3), lerp(a, b, 2 / 3), b)
def lerp(a, b, t): return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)


def way(*points, closed=False):
    """Through points (x, y) or (x, y, radius)."""
    pts = [(p[0], p[1], p[2] if len(p) > 2 else 0) for p in points]
    n = len(pts)
    corners = []
    for i, (x, y, r) in enumerate(pts):
        ends = not closed and i in (0, n - 1)
        if ends or not r:
            corners.append(((x, y), (x, y), None, None)); continue
        px, py, _ = pts[i - 1]; qx, qy, _ = pts[(i + 1) % n]
        la, lb = math.hypot(px - x, py - y), math.hypot(qx - x, qy - y)
        a, b = ((px - x) / la, (py - y) / la), ((qx - x) / lb, (qy - y) / lb)
        turn = math.pi - math.acos(max(-1, min(1, a[0] * b[0] + a[1] * b[1])))
        near, pull = r * math.tan(turn / 2), 4 / 3 * math.tan(turn / 4) * r
        room = min(la * (1 if not closed and i - 1 == 0 else .5), lb * (1 if not closed and i + 1 == n - 1 else .5))
        t = min(near * SMOOTH, max(room, near))
        h = min(pull + 4 * (t - near) / 3, t)
        corners.append(((x + a[0] * t, y + a[1] * t), (x + b[0] * t, y + b[1] * t), (x + a[0] * (t - h), y + a[1] * (t - h)), (x + b[0] * (t - h), y + b[1] * (t - h))))
    segs = []
    for i, (into, out, c, d) in enumerate(corners):
        if c: segs.append((into, c, d, out))
        after = corners[(i + 1) % n][0]
        if (i < n - 1 or closed) and math.dist(out, after) > .02: segs.append(seg(out, after))
    return [Line(segs, closed)]


def box(x0, y0, x1, y1, r):
    """Begins in the middle of the top, so it is drawn on from there."""
    m = (x0 + x1) / 2
    return way((m, y0), (x1, y0, r), (x1, y1, r), (x0, y1, r), (x0, y0, r), closed=True)


def at(cx, cy, r, deg):
    """A point of a circle, in degrees from the top and to the right."""
    a = math.radians(deg)
    return (cx + r * math.sin(a), cy - r * math.cos(a))


def arc(cx, cy, r, start, end):
    n = max(1, math.ceil(abs(end - start) / 90 - 1e-6)); step = math.radians((end - start) / n); k = 4 / 3 * math.tan(step / 4) * r
    segs = []
    for i in range(n):
        a = math.radians(start) + step * i; b = a + step
        p, q = (cx + r * math.sin(a), cy - r * math.cos(a)), (cx + r * math.sin(b), cy - r * math.cos(b))
        segs.append((p, (p[0] + k * math.cos(a), p[1] + k * math.sin(a)), (q[0] - k * math.cos(b), q[1] - k * math.sin(b)), q))
    return [Line(segs)]


def circle(cx, cy, r):
    line = arc(cx, cy, r, 0, 360)[0]
    return [Line(line.segs, True, ("circle", cx, cy, r))]


def dot(x, y, r=.4): return circle(x, y, r)


def tip(x, y, dx, dy, size, r=.7):
    """The head of an arrow that arrives at x, y. None without a size."""
    if not size: return []
    n = math.hypot(dx, dy); dx, dy = dx / n, dy / n
    return way((x - size * (dx - dy), y - size * (dy + dx)), (x, y, r), (x - size * (dx + dy), y - size * (dy - dx)))


def arrow(x0, y0, x1, y1, size):
    n = math.hypot(x1 - x0, y1 - y0); u = .3
    return way((x0, y0), (x1 - (x1 - x0) / n * u, y1 - (y1 - y0) / n * u)) + tip(x1, y1, x1 - x0, y1 - y0, size)


def round_arrow(cx, cy, r, start, end, size):
    """An arrow along a circle. Its head looks along the line it has just come, so that it sits straight."""
    p = at(cx, cy, r, end); q = at(cx, cy, r, end - math.copysign(24, end - start))
    return arc(cx, cy, r, start, end) + tip(*p, p[0] - q[0], p[1] - q[1], size, .5)


NUM = re.compile(r"[a-zA-Z]|[-+]?(?:\d*\.\d+|\d+)")


def curve(d):
    """A path in SVG words, M L H V C S Z and their small ones."""
    t = NUM.findall(d); out = []; i = 0; x = y = 0.0; cmd = None; segs = []; start = (0, 0); last = None
    def take(k):
        nonlocal i
        v = [float(n) for n in t[i:i + k]]; i += k; return v
    while i < len(t):
        if t[i].isalpha(): cmd = t[i]; i += 1
        low, rel = cmd.lower(), cmd.islower(); ox, oy = (x, y) if rel else (0, 0)
        if low == "m":
            if segs: out.append(Line(segs)); segs = []
            a, b = take(2); x, y = ox + a, oy + b; start = (x, y); cmd = "l" if rel else "L"; last = None; continue
        if low == "z":
            if math.dist((x, y), start) > .01: segs.append(seg((x, y), start))
            out.append(Line(segs, True)); segs = []; x, y = start; continue
        p = (x, y)
        if low == "l": a, b = take(2); q = (ox + a, oy + b); segs.append(seg(p, q)); last = None
        elif low == "h": a, = take(1); q = (ox + a, y); segs.append(seg(p, q)); last = None
        elif low == "v": a, = take(1); q = (x, oy + a); segs.append(seg(p, q)); last = None
        elif low == "c": v = take(6); c, e, q = [(ox + v[j], oy + v[j + 1]) for j in (0, 2, 4)]; segs.append((p, c, e, q)); last = e
        elif low == "s":
            v = take(4); e, q = [(ox + v[j], oy + v[j + 1]) for j in (0, 2)]
            c = (2 * x - last[0], 2 * y - last[1]) if last else p; segs.append((p, c, e, q)); last = e
        x, y = q
    if segs: out.append(Line(segs))
    return out


def each(shape, f, keep=None):
    return [Line([tuple(f(p) if p else None for p in s) for s in line.segs], line.closed, keep(line.form) if line.form and keep else None) for line in shape]
def move(shape, dx, dy): return each(shape, lambda p: (p[0] + dx, p[1] + dy), lambda f: (f[0], f[1] + dx, f[2] + dy, f[3]))
def turn(shape, deg, cx=12, cy=12):
    a = math.radians(deg); c, s = math.cos(a), math.sin(a)
    go = lambda p: (cx + (p[0] - cx) * c - (p[1] - cy) * s, cy + (p[0] - cx) * s + (p[1] - cy) * c)
    return each(shape, go, lambda f: (f[0], *go((f[1], f[2])), f[3]))
def mirror(shape): return each(shape, lambda p: (24 - p[0], p[1]), lambda f: (f[0], 24 - f[1], f[2], f[3]))
def flip(shape): return each(shape, lambda p: (p[0], 24 - p[1]), lambda f: (f[0], f[1], 24 - f[2], f[3]))
def back(shape):
    """The same line drawn from its other end."""
    return [Line([(b, d, c, a) for a, c, d, b in reversed(line.segs)], line.closed) for line in shape]


def split(s, t):
    a, c, d, b = full(s); p, q, r = lerp(a, c, t), lerp(c, d, t), lerp(d, b, t); u, v = lerp(p, q, t), lerp(q, r, t); m = lerp(u, v, t)
    return (a, p, u, m), (m, v, r, b)
def on(s, t):
    a, c, d, b = full(s); u = 1 - t
    return tuple(u ** 3 * a[k] + 3 * u * u * t * c[k] + 3 * u * t * t * d[k] + t ** 3 * b[k] for k in (0, 1))
def part(s, t0, t1):
    if s[1] is None: return seg(lerp(s[0], s[3], t0), lerp(s[0], s[3], t1))
    right = split(s, t0)[1] if t0 > 0 else full(s)
    return split(right, (t1 - t0) / (1 - t0))[0] if t1 < 1 else right


def cut(shape, hidden, least=.9):
    """Takes away what lies where [hidden] says. Crumbs shorter than [least] go too."""
    out = []
    for line in shape:
        runs, run = [], []
        for s in line.segs:
            n = 160; seen = [not hidden(on(s, (i + .5) / n)) for i in range(n)]; i = 0
            while i < n:
                if not seen[i]:
                    if run: runs.append(run); run = []
                    i += 1; continue
                j = i
                while j < n and seen[j]: j += 1
                run.append(part(s, i / n, j / n) if (i, j) != (0, n) else s); i = j
                if j < n: runs.append(run); run = []
        whole = line.closed and not runs and run
        if run:
            if line.closed and runs and math.dist(run[-1][3], runs[0][0][0]) < .01: runs[0] = run + runs[0]
            else: runs.append(run)
        if whole: out.append(line); continue
        out += [Line(r) for r in runs if length([Line(r)]) >= least]
    return out


def away(cx, cy, r): return lambda p: math.dist(p, (cx, cy)) < r


SLASH = (4.4, 4.4, 19.6, 19.6)
def off(shape):
    """Crossed out from the upper left. The picture keeps its distance on the upper side of the line."""
    def near(p):
        d = (p[0] - p[1]) / math.sqrt(2)
        return -.1 < d < GAP
    return cut(shape, near, 1.6) + way(SLASH[:2], SLASH[2:])


def length(shape):
    total = 0
    for line in shape:
        for s in line.segs:
            if s[1] is None: total += math.dist(s[0], s[3]); continue
            p = s[0]
            for i in range(1, 17): q = on(s, i / 16); total += math.dist(p, q); p = q
    return total


def bounds(shape):
    pts = [on(s, i / 16) for line in shape for s in line.segs for i in range(17)]
    return min(p[0] for p in pts), min(p[1] for p in pts), max(p[0] for p in pts), max(p[1] for p in pts)


def num(v):
    v = f"{v:.2f}".rstrip("0").rstrip("."); return "0" if v in ("-0", "") else v


def words(shape):
    """The shape as path words."""
    out = []
    for line in shape:
        if line.form:
            _, cx, cy, r = line.form
            # A stroke wider than its circle leaves a hole in the middle. A point fills it.
            if r < 1.2: out.append(f"M{num(cx)} {num(cy)}h0.01")
            out.append(f"M{num(cx)} {num(cy - r)}a{num(r)} {num(r)} 0 1 1 0 {num(2 * r)}a{num(r)} {num(r)} 0 1 1 0 {num(-2 * r)}z"); continue
        x, y = line.segs[0][0]; s = f"M{num(x)} {num(y)}"
        for a, c, d, b in line.segs:
            if c: s += f"C{num(c[0])} {num(c[1])} {num(d[0])} {num(d[1])} {num(b[0])} {num(b[1])}"
            elif abs(a[1] - b[1]) < .004: s += f"H{num(b[0])}"
            elif abs(a[0] - b[0]) < .004: s += f"V{num(b[1])}"
            else: s += f"L{num(b[0])} {num(b[1])}"
        out.append(s + ("z" if line.closed else ""))
    return "".join(out)
