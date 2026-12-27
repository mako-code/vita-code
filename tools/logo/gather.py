"""The mark of the app: threads come down side by side, turn, and leave as one wave, which is also a V.

All of it is one line, the spine, and distances from it. The spine is two cubics that meet level at the bottom of the bowl
and bend equally there. Lengths are on a grid of 24, y grows downwards. See docs/ICONS.md for why each number is what it is.
"""
from math import atan2, cos, hypot, pi, sin, sqrt

def soft(x):
    x = max(0., min(1., x))
    return x * x * (3 - 2 * x)

def crossing(p, q, r, s):
    """Where p-q and r-s cross, as shares of the two, or None."""
    d = (q[0] - p[0]) * (s[1] - r[1]) - (q[1] - p[1]) * (s[0] - r[0])
    if abs(d) < 1e-12: return None
    a = ((r[0] - p[0]) * (s[1] - r[1]) - (r[1] - p[1]) * (s[0] - r[0])) / d
    b = ((r[0] - p[0]) * (q[1] - p[1]) - (r[1] - p[1]) * (q[0] - p[0])) / d
    return (a, b) if 0 <= a <= 1 and 0 <= b <= 1 else None

class Gather:
    """
    threads, thick, gap   how many, how thick each is, and the air between two
    stream                how wide they are together once they have become one, from `one` on
    stops, narrows        where the gaps end on the way up, the inner one first, and how much of their width is left there
    notch                 the circle on which the inside turns from the last thread to the stream
    bend                  radius of the spine at the bottom
    top, right            the two straight cuts
    """
    def __init__(self, threads, thick, gap, stream, stops, narrows, notch, bend, begin=(1.9, -1.), falls=(3.5, 8.8), bottom=(11.3, 18.6),
                 end=(25.6, 5.4), leaves=(-9.8, 0.), one=(.1, .8), top=3.8, right=22.4):
        self.threads, self.thick, self.gap, self.stream, self.stops, self.narrows, self.notch = threads, thick, gap, stream, stops, narrows, notch
        self.one, self.top, self.right = one, top, right
        down, out = (begin[0] + falls[0], begin[1] + falls[1]), (end[0] + leaves[0], end[1] + leaves[1])
        # A cubic whose handle is h long, with the next one d away from its line, begins with the radius 1.5 h h / d.
        left, over = sqrt(bend * (bottom[1] - down[1]) / 1.5), sqrt(bend * (bottom[1] - out[1]) / 1.5)
        self.left = begin, down, (bottom[0] - left, bottom[1]), bottom
        self.up = bottom, (bottom[0] + over, bottom[1]), out, end
        self.turn()

    def at(self, u):
        """At u, from -1 over 0 at the bottom to 1: x, y, the direction to the inside, and the length of one u."""
        p, v = (self.left, u + 1) if u < 0 else (self.up, u)
        m = 1 - v
        x, y = (m ** 3 * p[0][k] + 3 * m * m * v * p[1][k] + 3 * m * v * v * p[2][k] + v ** 3 * p[3][k] for k in (0, 1))
        dx, dy = (3 * (m * m * (p[1][k] - p[0][k]) + 2 * m * v * (p[2][k] - p[1][k]) + v * v * (p[3][k] - p[2][k])) for k in (0, 1))
        long = hypot(dx, dy)
        return x, y, dy / long, -dx / long, long

    def aside(self, u, away):
        x, y, nx, ny, _ = self.at(u)
        return x + nx * away, y + ny * away

    @property
    def bundle(self): return self.threads * self.thick + (self.threads - 1) * self.gap

    def half(self, u):
        return (self.bundle + (self.stream - self.bundle) * soft((u - self.one[0]) / (self.one[1] - self.one[0]))) / 2

    def air(self, n, u):
        """Half the width of gap n at u. It ends in half a circle, and beyond that there is none."""
        stop = self.stops[n]
        half = self.gap / 2 * (1 + (self.narrows - 1) * soft((u + .1) / (stop + .1)))
        over = (u - stop) * self.at(stop)[4]
        return half if over <= 0 else sqrt(max(half * half - over * over, 0.))

    def middle(self, n, u):
        """How far to the inside the middle of gap n lies. It keeps its share of the width."""
        return ((self.threads - 2) / 2 - n) * (self.thick + self.gap) * 2 * self.half(u) / self.bundle

    @property
    def edges(self): return 2 * self.threads

    def edge(self, k, u):
        """The edges from the inside out: two of each thread."""
        if k == 0: return self.inside(u)
        if k == self.edges - 1: return self.aside(u, -self.half(u))
        n = (k - 1) // 2
        return self.aside(u, self.middle(n, u) + (self.air(n, u) if k % 2 else -self.air(n, u)))

    def turn(self):
        """The inside is wound tighter than a line at that distance can be. It turns on a circle that touches both sides."""
        many = 1200
        us = [-1 + 2 * i / many for i in range(many + 1)]
        far = [self.aside(u, self.half(u) + self.notch) for u in us]
        # Both sides are straight enough to look for the crossing from the bottom outwards.
        for i in range(many // 2, 0, -1):
            for j in range(many // 2 + 1, many):
                if abs(far[i][0] - far[j][0]) > .1 or abs(far[i][1] - far[j][1]) > .1: continue
                cross = crossing(far[i - 1], far[i], far[j], far[j + 1])
                if cross is None: continue
                self.round = far[i - 1][0] + cross[0] * (far[i][0] - far[i - 1][0]), far[i - 1][1] + cross[0] * (far[i][1] - far[i - 1][1])
                self.leaves, self.returns = us[i - 1] + cross[0] * 2 / many, us[j] + cross[1] * 2 / many
                a, b = (self.aside(u, self.half(u)) for u in (self.leaves, self.returns))
                self.from_, self.to = (atan2(p[1] - self.round[1], p[0] - self.round[0]) for p in (a, b))
                if self.from_ < self.to: self.from_ += 2 * pi
                return
        raise ValueError('the inside does not cross itself')

    def inside(self, u):
        if u <= self.leaves or u >= self.returns: return self.aside(u, self.half(u))
        angle = self.from_ + (self.to - self.from_) * (u - self.leaves) / (self.returns - self.leaves)
        return self.round[0] + self.notch * cos(angle), self.round[1] + self.notch * sin(angle)

    def cut(self, k, ends):
        """Where edge k meets the level cut, or the upright one at its [ends]."""
        a, b = (.5, 1.) if ends else (-1., -.2)
        good = (lambda p: p[0] >= self.right) if ends else (lambda p: p[1] >= self.top)
        for _ in range(60):
            m = (a + b) / 2
            if good(self.edge(k, m)): b = m
            else: a = m
        return b

    # ---- as a path

    def outline(self, scale=1., x=0., y=0., digits=2):
        """One closed line round everything, in cubics and arcs."""
        def num(v):
            s = f'{v:.{digits}f}'.rstrip('0').rstrip('.')
            return '0' if s in ('', '-0') else s
        def point(p): return f'{num(p[0] * scale + x)},{num(p[1] * scale + y)}'
        def run(k, a, b, pieces):
            """Edge k from a to b in cubics that have its direction where they meet."""
            out, e = '', 1e-5 if b > a else -1e-5
            for i in range(pieces):
                s, t = a + (b - a) * i / pieces, a + (b - a) * (i + 1) / pieces
                p, q, p1, q1 = self.edge(k, s), self.edge(k, t), self.edge(k, s + e), self.edge(k, t - e)
                w = (t - s) / e / 3
                out += f'C{point((p[0] + (p1[0] - p[0]) * w, p[1] + (p1[1] - p[1]) * w))} {point((q[0] + (q1[0] - q[0]) * w, q[1] + (q1[1] - q[1]) * w))} {point(q)}'
            return out
        last = self.edges - 1
        d = 'M' + point(self.edge(last, self.cut(last, False))) + run(last, self.cut(last, False), 0, 3) + run(last, 0, self.cut(last, True), 5)
        d += 'L' + point(self.edge(0, self.cut(0, True))) + run(0, self.cut(0, True), self.returns, 3)
        radius = num(self.notch * scale)
        d += f'A{radius},{radius} 0 0 1 {point(self.edge(0, self.leaves))}' + run(0, self.leaves, self.cut(0, False), 3)
        for n in range(self.threads - 1):
            stop, radius = self.stops[n], num(self.air(n, self.stops[n]) * scale)
            d += 'L' + point(self.edge(2 * n + 1, self.cut(2 * n + 1, False))) + run(2 * n + 1, self.cut(2 * n + 1, False), 0, 3) + run(2 * n + 1, 0, stop, 2)
            d += f'A{radius},{radius} 0 0 1 {point(self.edge(2 * n + 2, stop))}' + run(2 * n + 2, stop, 0, 2) + run(2 * n + 2, 0, self.cut(2 * n + 2, False), 3)
        return d + 'Z'

    # ---- as columns, to measure it

    def columns(self, many):
        """The edges at so many places along the spine. The first lie on the level cut and the last on the upright one."""
        begins, stops = [self.cut(k, False) for k in range(self.edges)], [self.cut(k, True) for k in range(self.edges)]
        return [[self.edge(k, begins[k] + (stops[k] - begins[k]) * i / many) for k in range(self.edges)] for i in range(many + 1)]

    def mesh(self, many):
        """The same for the opening, which draws it with the mesh of the wave: more places where it bends, and where a gap ends."""
        first, last = self.cut(self.edges // 2, False), self.cut(self.edges // 2, True)
        ends = sorted(s + self.gap * self.narrows / 2 / self.at(s)[4] * part for s in self.stops for part in (0., .5, .8, .95, 1.))
        ends += [self.leaves, (self.leaves + self.returns) / 2, self.returns]
        way = [0.]
        fine = [first + (last - first) * i / 4000 for i in range(4001)]
        for a, b in zip(fine, fine[1:]):
            (x0, y0, nx0, ny0, _), (x1, y1, nx1, ny1, _) = self.at(a), self.at(b)
            way.append(way[-1] + hypot(x1 - x0, y1 - y0) + 14 * hypot(nx1 - nx0, ny1 - ny0))
        plain = many - len(ends)
        us = sorted(ends + [fine[min(range(4001), key=lambda i: abs(way[i] - way[-1] * n / (plain - 1)))] for n in range(plain)])
        begins, stops = [self.cut(k, False) for k in range(self.edges)], [self.cut(k, True) for k in range(self.edges)]
        def place(k, u):
            # Only near the cuts an edge has a column of its own.
            return self.edge(k, u + (begins[k] - first) * (1 - soft((u - first) / .45)) + (stops[k] - last) * soft((u - last + .22) / .22))
        return [[place(k, u) for k in range(self.edges)] for u in us]

    # ---- how it sits

    def box(self):
        all_ = self.columns(400)
        xs, ys = [p[0] for c in all_ for p in c], [p[1] for c in all_ for p in c]
        return min(xs), min(ys), max(xs), max(ys)

    def circle(self):
        """Middle and radius of the smallest circle round it."""
        all_ = self.columns(400)
        pts = [p for c in all_ for p in (c[0], c[-1])] + [p for p in all_[0]]
        far = lambda q: max(hypot(x - q[0], y - q[1]) for x, y in pts)
        c, step = (12., 12.), 2.
        while step > .001:
            best = min(((c[0] + a * step, c[1] + b * step) for a, b in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1))), key=far)
            if best == c: step /= 2
            c = best
        return c[0], c[1], far(c)

    def ink(self):
        """The middle of its weight."""
        all_ = self.columns(400)
        area = x = y = 0.
        for a, b in zip(all_, all_[1:]):
            for k in range(0, self.edges, 2):
                q = a[k], a[k + 1], b[k + 1], b[k]
                w = abs(sum(q[i][0] * q[(i + 1) % 4][1] - q[(i + 1) % 4][0] * q[i][1] for i in range(4))) / 2
                area += w; x += w * sum(p[0] for p in q) / 4; y += w * sum(p[1] for p in q) / 4
        return x / area, y / area

# The mark, and the drawing of its own for 24 dp and below. There two threads stand for the many: three would need gaps
# finer than a point of a plain screen.
MARK = Gather(threads=3, thick=1.8, gap=1.25, stream=4.9, stops=(.42, .37), narrows=.75, notch=.5, bend=2.75)
SMALL = Gather(threads=2, thick=2.4, gap=2.1, stream=4.8, stops=(.28,), narrows=1., notch=.6, bend=2.8)
