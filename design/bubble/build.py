#!/usr/bin/env python3
"""Draws the pear: every state, both sheets, the parts, the rig in design/purposed/Pear Assistant.html, and the app's pear.json.

One pear, one size, one place (240 x 240, feet on y=230). A state is only a pose of it: change a part or a
pose here and run `python3 design/bubble/build.py`; no picture is edited by hand. Nothing has a background.
`--check` writes nothing and fails when a file is not what this draws (tools/check-ui-consistency.sh).
"""
import itertools, json, math, re, sys
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).parent
PAGE = HERE.parent / "purposed" / "Pear Assistant.html"
APP = HERE.parents[1] / "app/src/main/assets/pear/pear.json"
ACCENTS = HERE.parents[1] / "app/src/test/resources/pear/accents.json"

# ---------------------------------------------------------------- colours
# The body is the blue of iCode's mark. What is warm in the mark is the accent the user chose: leaf, dot, signs, laptop.
BODY = dict(lit="#d6eeff", soft="#84c4ff", main="#2f84fb", deep="#0c43d6", ink="#0a2272", rim="#9beaff")
ACCENT = "#ff6b2c"
FIXED = dict(amber="#ffc24b", green="#43d9a3", red="#ff5449", face="#0a1033", white="#ffffff", cheek="#ff9dbd",
             throat="#4a0a2c", tongue="#ff5c8d", dark="#101a33")


def oklch(hexa):
    r, g, b = (int(hexa[i:i + 2], 16) / 255 for i in (1, 3, 5))
    r, g, b = (c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in (r, g, b))
    l = (.4122214708 * r + .5363325363 * g + .0514459929 * b) ** (1 / 3)
    m = (.2119034982 * r + .6806995451 * g + .1073969566 * b) ** (1 / 3)
    s = (.0883024619 * r + .2817188376 * g + .6299787005 * b) ** (1 / 3)
    L = .2104542553 * l + .793617785 * m - .0040720468 * s
    a = 1.9779984951 * l - 2.428592205 * m + .4505937099 * s
    b = .0259040371 * l + .7827717662 * m - .808675766 * s
    return L, math.hypot(a, b), math.degrees(math.atan2(b, a)) % 360


def from_oklch(L, C, H):
    a, b = C * math.cos(math.radians(H)), C * math.sin(math.radians(H))
    l, m, s = ((L + .3963377774 * a + .2158037573 * b) ** 3, (L - .1055613458 * a - .0638541728 * b) ** 3,
               (L - .0894841775 * a - 1.291485548 * b) ** 3)
    rgb = (4.0767416621 * l - 3.3077115913 * m + .2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - .3413193965 * s,
           -.0041960863 * l - .7034186147 * m + 1.707614701 * s)
    out = (12.92 * c if c <= .0031308 else 1.055 * c ** (1 / 2.4) - .055 for c in (max(0, min(1, c)) for c in rgb))
    return "#" + "".join(f"{round(max(0, min(1, c)) * 255):02x}" for c in out)


def on_colour(accent):
    """Black or white, whichever reads better on it: the app's own rule for text on the accent."""
    r, g, b = ((c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4) for c in (int(accent[i:i + 2], 16) / 255 for i in (1, 3, 5)))
    seen = .2126 * r + .7152 * g + .0722 * b + .05
    return "#000000" if seen / .05 >= 1.05 / seen else "#ffffff"


def ramp(accent):
    """Light, itself, deep, and what is drawn on it: lighter goes towards yellow and deeper away from it, as light does on a leaf.

    An accent close to black or white, which a user may type, is brought to where leaf and signs can be seen."""
    L, C, H = oklch(accent)
    if not .45 <= L <= .92:
        L = max(.45, min(.92, L))
        accent = from_oklch(L, C, H)
    turn = max(-34, min(34, (100 - H + 180) % 360 - 180)) if C > .04 else 0
    return dict(glow=from_oklch(min(.93, L + .17), C * .92, H + turn), accent=accent,
                burn=from_oklch(max(.2, L - .17), C * .95, H - turn * .3), mark=on_colour(accent))


COLOURS = {**FIXED, **BODY, **ramp(ACCENT)}

# ---------------------------------------------------------------- the body, from the first drawing
N = r"-?\d+(?:\.\d+)?"


def bake(d, sx, sy, tx, ty):
    """Path [d] moved into the 240 box for good, so no picture carries a matrix."""
    across = itertools.cycle((True, False))
    return re.sub(N, lambda m: f"{float(m[0]) * sx + tx if next(across) else float(m[0]) * sy + ty:.1f}".removesuffix(".0"), d)


OUTLINE = ("M636 375.7C708.4 376.7 768.9 428.1 798.5 484.6C832.2 549.1 862.7 614.4 885.7 688.8C900.5 736.9 900.8 790.6 "
           "877.2 838.4C831.5 930.7 723.6 975.6 627 975.6C499.6 975.7 352.4 895.2 340.8 765.7C333.8 686.7 375.9 619.2 "
           "418.3 551.3C448.4 503.1 479.4 449.8 525.6 413.9C556.9 389.6 596 375.1 636 375.7Z")
B = (.26, .26, -40.4, -33.7)
S = (.285, .275, 125 - 645 * .285, 67 - 392 * .275)
SHAPE = bake(OUTLINE, *B)
RIM_L = bake("M627 975.6C499.6 975.7 352.4 895.2 340.8 765.7C333.8 686.7 375.9 619.2 418.3 551.3C448.4 503.1 479.4 449.8 525.6 413.9", *B)
RIM_R = bake("M700 392C740 412 778 445 798.5 484.6C832.2 549.1 862.7 614.4 885.7 688.8C900.5 736.9 900.8 790.6 877.2 838.4C848 897 794 936 735 957", *B)
STEM = bake("M589 318C583 306 592 294 606 294C618 295 630 304 639 318C651 337 656 358 656 396L630 396C632 362 626 349 616 338C608 330 595 328 589 318Z", *S)
STEM_LIT = bake("M595 312C597 303 603 302 610 304C619 307 627 316 633 328", *S)
LEAF = bake("M671 396C665 372 692 358.5 722 355.5C780 350.5 812 325 831.5 288C843.5 264 849 241 851 223C852.5 211 846 207 832.5 205.5C816 204 797 204 781 206C721.5 215 686 242 669.5 280C655 316 661 340 668 362C671.5 374 669 386 664 396Z", *S)
LEAF_TOP = bake("M670 384C661 362 650 334 655 303C667 246 717 207 790 205C815 204 838 206 848 215C806 232 765 252 733 281C698 312 676 344 670 384Z", *S)
LEAF_RIB = bake("M669 390C676 345 702 308 735 280C771 250 810 232 846 218C810 245 775 268 745 298C714 328 692 355 681 390Z", *S)
LEAF_LIT = bake("M668 340C664 318 668 292 684 270C706 238 744 221 786 218", *S)
BADGE = bake("M607 812C609 809 612 808 616 808L642 808C648 808 650 812 648 817C640 830 632 845 628 857C624 868 627 874 634 873C639 872 644 869 648 865C652 861 657 865 654 870C643 887 628 898 611 897C592 896 579 885 580 868C581 852 592 832 603 817Z",
             .2676, .2467, 110.5 - 580 * .2676, 178.4 - 808 * .2467)
FOOT = "M-11 -15C-18 -4 -17 8 -3 8C9 8 17 7 15 -4C14 -9 13 -13 11 -15Z"
MITT = "M-8 -4C-12 6 -14 17 -13 27C-12 41 11 42 13 28C15 17 12 6 8 -4Z"
MITT_LIT = "M-7 8C-9 17 -9.5 23 -7.5 29"
HAND = "M-1 -8C-9 -8 -12 6 -13 18C-14 38 12 40 13 23C14 11 9 -8 -1 -8Z"

# ---------------------------------------------------------------- shades
def lin(i, x1, y1, x2, y2, *stops):
    return i, f'<linearGradient id="{i}" gradientUnits="userSpaceOnUse" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}">{_stops(stops)}</linearGradient>'


def rad(i, x, y, r, *stops):
    return i, f'<radialGradient id="{i}" gradientUnits="userSpaceOnUse" cx="{x}" cy="{y}" r="{r}">{_stops(stops)}</radialGradient>'


def _stops(stops):
    return "".join(f'<stop offset="{at}" stop-color="@{c}@"' + (f' stop-opacity="{o[0]}"' if o else "") + "/>" for at, c, *o in stops)


SHADES = dict([
    lin("p-body", 74, 74, 170, 222, (0, "lit"), (.34, "soft"), (.68, "main"), (1, "deep")),
    rad("p-shine", 95, 108, 58, (0, "white", .72), (.5, "white", .3), (1, "white", 0)),
    rad("p-floor", 132, 222, 74, (0, "deep", .85), (.55, "deep", .4), (1, "deep", 0)),
    lin("p-line", 50, 120, 190, 180, (0, "main"), (.45, "ink"), (1, "deep")),
    lin("p-rim-l", 60, 210, 96, 74, (0, "soft", 0), (.35, "lit", .7), (1, "white", .95)),
    lin("p-rim-r", 148, 74, 176, 214, (0, "white", .35), (.45, "rim", .95), (1, "rim", 0)),
    lin("p-leaf", 180, 18, 134, 66, (0, "accent"), (1, "burn")),
    lin("p-leaf-top", 178, 16, 130, 64, (0, "glow"), (.55, "glow"), (1, "accent")),
    lin("p-stem", 108, 40, 128, 68, (0, "main"), (1, "ink")),
    lin("p-arm-l", -10, 4, 10, 40, (0, "lit"), (.5, "soft"), (1, "main")),
    lin("p-arm-r", -10, 4, 10, 40, (0, "soft"), (.5, "main"), (1, "deep")),
    lin("p-foot", 0, -14, 0, 8, (0, "ink"), (1, "main")),
    lin("p-iris", 0, -13, 0, 13, (0, "face"), (.5, "face"), (1, "main")),
    rad("p-mouth", 0, 9, 13, (0, "throat"), (1, "face")),
    lin("p-badge", 0, 178, 0, 201, (0, "white"), (1, "lit")),
    lin("p-lid", 79, 163, 151, 214, (0, "glow"), (.5, "accent"), (1, "accent")),
    rad("p-glow", 0, 0, 44, (0, "white", .75), (.5, "white", .32), (1, "white", 0)),
])

# ---------------------------------------------------------------- parts
def st(colour, w):
    return f'fill="none" stroke="{colour}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round"'


def ink(d, colour, w, edge=3.6):
    """A line of a sign, with the pear's own dark edge, so it reads over any app."""
    return f'<path d="{d}" {st("@ink@", round(w + edge, 1))}/><path d="{d}" {st(colour, w)}/>'


EDGE = 'stroke="@ink@" stroke-width="2.2" stroke-linejoin="round"'
ACC, AMB, GRN, RED, FACE, WHT = "@accent@", "@amber@", "@green@", "@red@", "@face@", "@white@"
SPROUT = (f'<path d="{STEM}" fill="url(#p-stem)" stroke="@ink@" stroke-width="1.8" stroke-linejoin="round"/><path d="{STEM_LIT}" {st("@lit@", 2)}/>'
          f'<path d="{LEAF}" fill="url(#p-leaf)"/><g clip-path="url(#p-leaf-clip)"><path d="{LEAF_TOP}" fill="url(#p-leaf-top)"/><path d="{LEAF_RIB}" fill="@burn@" opacity=".6"/></g>'
          f'<path d="{LEAF_LIT}" {st(WHT, 2.4)} opacity=".8"/><path d="{LEAF}" {st("@burn@", 2)}/>')
TORSO = (f'<path d="{SHAPE}" fill="url(#p-body)"/><path d="{SHAPE}" fill="url(#p-shine)"/><path d="{SHAPE}" fill="url(#p-floor)"/>'
         f'<g clip-path="url(#p-clip)"><path d="{RIM_L}" {st("url(#p-rim-l)", 7)}/><path d="{RIM_R}" {st("url(#p-rim-r)", 7)}/></g>'
         f'<path d="{SHAPE}" fill="none" stroke="url(#p-line)" stroke-width="2.6"/>'
         '<ellipse cx="104" cy="82" rx="11.5" ry="4.6" transform="rotate(-47 104 82)" fill="@white@"/>')
LETTER = f'<path d="{BADGE}" fill="url(#p-badge)"/><ellipse cx="126.4" cy="171.4" rx="5.4" ry="4.2" transform="rotate(-10 126.4 171.4)" fill="@accent@"/>'
FEET = "".join(f'<path d="{FOOT}" transform="translate({x} 222)" fill="url(#p-foot)" stroke="@ink@" stroke-width="2" stroke-linejoin="round"/>' for x in (98, 146))
CHEEKS = tuple(f'<ellipse cx="{x}" cy="{y}" rx="9" ry="5.4" fill="@cheek@" opacity=".85"/>' for x, y in ((76, 149), (167, 151)))
# Seen from behind, as the pear sits at it: the back of the lid leans towards us, the rest of it is behind the lid.
# It is lit like the leaf and takes the accent as the leaf does.
LAPTOP = ('<path d="M80 214H164V217Q164 221 160 221H84Q80 221 80 217Z" fill="@burn@" stroke="@ink@" stroke-width="2.2" stroke-linejoin="round"/>'
          '<path d="M77.5 170Q77.5 163 84.5 163H159.5Q166.5 163 166.5 170L165 214H79Z" fill="url(#p-lid)" stroke="@ink@" stroke-width="2.4" stroke-linejoin="round"/>'
          f'<path d="M85 167.2H159" {st("@white@", 2.2)} opacity=".75"/><path d="M104 214.6H140" {st("@ink@", 3.4)}/>'
          # iCode's round mark: on the deep blue every accent keeps its dot to be seen.
          f'<circle cx="122" cy="190" r="17.5" fill="@ink@"/><g transform="translate(34.7 57.5) scale(.72)"><path d="{BADGE}" fill="@white@"/>'
          '<ellipse cx="126.4" cy="171.4" rx="5.8" ry="4.6" transform="rotate(-10 126.4 171.4)" fill="@accent@"/></g>')


def hangs(side, spec):
    """The right arm hanging down behind the body: only the end of its shine would show, a white speck."""
    return side == "r" and not spec[3] and spec[0] < 45


def arm(side, front=False, shine=True):
    """An arm from behind the body, or the same hand held in [front] of it, where both its ends are to be seen."""
    d = HAND if front else MITT
    return (f'<path d="{d}" fill="url(#p-arm-{side})" stroke="@ink@" stroke-width="2.4" stroke-linejoin="round"/>'
            + (f'<path class="shine" d="{MITT_LIT}" {st(WHT, 2.6)} opacity=".6"/>' if shine else ""))


def _open(rx, ry, look=(0, 0), iris=1.0):
    x, y = look
    return (f'<ellipse rx="{rx}" ry="{ry}" fill="@face@"/><ellipse rx="{rx - 2.6:.1f}" ry="{ry - 2.6:.1f}" fill="@white@"/>'
            f'<g class="look"><g transform="translate({x} {y})"><ellipse rx="{10.4 * iris:.1f}" ry="{12.8 * iris:.1f}" fill="url(#p-iris)"/>'
            f'<circle cx="-3.2" cy="-5" r="{4.2 * iris:.1f}" fill="@white@"/><circle cx="3.8" cy="4.5" r="1.9" fill="@white@" opacity=".9"/></g></g>')


def _lidded(rx, ry, outer, inner, side, look, iris=.8):
    """An open eye under a lid that runs from [outer] to [inner]; [side] is 1 for the left eye."""
    def cut(k):
        a, b = rx * k, ry * k
        x = lambda y: a * math.sqrt(1 - (y / b) ** 2)
        left, right = (outer * k, inner * k) if side == 1 else (inner * k, outer * k)
        return f"M{-x(left):.1f} {left:.1f}L{x(right):.1f} {right:.1f}A{a:.1f} {b:.1f} 0 1 1 {-x(left):.1f} {left:.1f}Z"
    px, py = look
    return (f'<path d="{cut(1)}" fill="@face@" stroke="@face@" stroke-width="2.6" stroke-linejoin="round"/><path d="{cut(.82)}" fill="@white@"/>'
            f'<g class="look"><g transform="translate({px * side} {py})"><ellipse rx="{10.4 * iris:.1f}" ry="{12 * iris:.1f}" fill="url(#p-iris)"/>'
            f'<circle cx="-2.8" cy="-3" r="3.2" fill="@white@"/><circle cx="3.2" cy="4" r="1.6" fill="@white@" opacity=".9"/></g></g>')


def eyes(kind):
    """The left and right eye, each drawn round its own middle."""
    line = lambda d, w=5.6: f'<path d="{d}" {st(FACE, w)}/>'
    both = lambda e: (e, e)
    return {
        "open": both(_open(15, 17.6)), "left": both(_open(15, 17.6, (-2.4, .4))), "up": both(_open(15, 17.6, (-2, -3))),
        "down": both(_open(15, 17.6, (0, 3.6), .88)), "wide": both(_open(17, 20, (0, 0), .78)),
        "happy": both(line("M-13 5Q0 -15 13 5")), "closed": both(line("M-12 -1Q0 11 12 -1", 5)),
        "squint": (line("M-10 -9L9 0L-10 9"), line("M10 -9L-9 0L10 9")),
        "sad": tuple(_lidded(15, 17, -3, -12, k, (.5, 3.2)) for k in (1, -1)),
        "peek": (_open(14, 17.6, (-2.4, 0)), _open(12, 17, (-2, 0))),
    }[kind]


BROWS = {
    "up": ("M-10 -26Q0 -31 9 -27", "M-9 -27Q0 -31 10 -26"), "worry": ("M-11 -22Q-2 -27 9 -29", "M-9 -29Q2 -27 11 -22"),
    "uneven": ("M-10 -23Q0 -26 10 -23", "M-10 -30Q0 -37 10 -30"),
}
MOUTHS = {
    "smile": f'<path d="M-9 -2Q0 7.5 9 -2" {st(FACE, 4.2)}/>',
    "grin": f'<path d="M-13 -5Q0 -1 13 -5C13 8 6 14 0 14C-6 14 -13 8 -13 -5Z" fill="url(#p-mouth)" stroke="@face@" stroke-width="2.6" stroke-linejoin="round"/>'
            '<path d="M-7.5 8Q0 1.5 7.5 8Q4 13 0 13Q-4 13 -7.5 8Z" fill="@tongue@"/>',
    "talk": '<ellipse cy="2" rx="8.5" ry="9" fill="url(#p-mouth)" stroke="@face@" stroke-width="2.6"/><path d="M-6 6Q0 1 6 6Q3 10 0 10Q-3 10 -6 6Z" fill="@tongue@"/>',
    "oh": '<ellipse cy="3" rx="6.5" ry="8.5" fill="url(#p-mouth)" stroke="@face@" stroke-width="2.6"/>',
    "small": f'<path d="M-5.5 0Q0 5 5.5 0" {st(FACE, 4)}/>',
    "hum": f'<path d="M-6 1.500L6 -.5" {st(FACE, 4)}/>',
    "wobble": f'<path d="M-10 2Q-5 -5 0 1T10 0" {st(FACE, 4)}/>',
    "frown": f'<path d="M-8 4Q0 -5 8 4" {st(FACE, 4.2)}/>',
}


def _spiral(cx, cy):
    pts = [(cx + (2 + a * .0205) * math.cos(math.radians(a)), cy + (2 + a * .0205) * math.sin(math.radians(a))) for a in range(0, 841, 40)]
    d = f"M{pts[0][0]:.1f} {pts[0][1]:.1f}"
    for i in range(1, len(pts) - 1):
        (x, y), (u, v) = pts[i], pts[i + 1]
        d += f"Q{x:.1f} {y:.1f} {(x + u) / 2:.1f} {(y + v) / 2:.1f}"
    return d


def _m(motion, inner, at=None):
    return f'<g class="{motion}"' + (f' style="transform-origin:{at[0]}px {at[1]}px"' if at else "") + f">{inner}</g>"


def _arc(r, cx=48, cy=92, a=42):
    x, y = r * math.cos(math.radians(a)), r * math.sin(math.radians(a))
    return ink(f"M{cx - x:.1f} {cy - y:.1f}A{r} {r} 0 0 0 {cx - x:.1f} {cy + y:.1f}", ACC, 5)


_star = lambda x, y, r: f'<path d="M{x} {y - r}Q{x + r * .16:.1f} {y - r * .16:.1f} {x + r * .72:.1f} {y}Q{x + r * .16:.1f} {y + r * .16:.1f} {x} {y + r}Q{x - r * .16:.1f} {y + r * .16:.1f} {x - r * .72:.1f} {y}Q{x - r * .16:.1f} {y - r * .16:.1f} {x} {y - r}Z" fill="@accent@" {EDGE}/>'
_tick = lambda *p: ink(f"M{p[0]} {p[1]}L{p[2]} {p[3]}", ACC, 6)
_bits = [(26, 58, "accent", 20), (52, 34, "green", -30), (18, 104, "amber", 50), (70, 62, "cheek", 10), (200, 86, "accent", -20), (222, 118, "green", 35),
         (212, 52, "amber", 15), (226, 160, "cheek", -40), (14, 152, "soft", 25)]
# Signs stand on one spot, the upper left: free of the leaf, and on the screen's side when docked right.
# An open sign says what goes on; a badge is one thing: a question, done, an error, a key.
SIGNS = {
    "wave": _m("m-flash", _tick(21, 114, 12, 110) + _tick(31, 102, 26, 93) + _tick(47, 99, 49, 89), (38, 118)),
    "sound": "".join(_m(f"m-ripple d{i}", _arc(r)) for i, r in enumerate((12, 23, 34))),
    "thought": "".join(_m(f"m-ripple d{i}", f'<circle cx="{x}" cy="{y}" r="{r}" fill="@accent@" {EDGE}/>') for i, (x, y, r) in enumerate(((34, 45, 11), (56, 66, 7), (71, 82, 4.4)))),
    "voice": "".join(_m(f"m-bar d{i % 3}", ink(f"M{x} {60 - h}V{60 + h}", ACC, 6), (x, 60)) for i, (x, h) in enumerate(((18, 6), (30, 13), (42, 19), (54, 13), (66, 6)))),
    "ask": _m("m-pop", f'<circle cx="42" cy="58" r="22" fill="@amber@" {EDGE}/><path d="M35 52C35 42 50 42 50 52C50 59 42.5 58 42.5 65" {st("@dark@", 5.4)}/><circle cx="42.5" cy="73" r="3.2" fill="@dark@"/>', (42, 58)),
    "touch": _m("m-ring", f'<circle cx="22" cy="110" r="12.5" {st("@ink@", 6.8)}/><circle cx="22" cy="110" r="12.5" {st(ACC, 3.6)}/>', (22, 110)) + f'<circle cx="22" cy="110" r="5.2" fill="@accent@" {EDGE}/>',
    "code": ink("M29 47L15 60L29 73M57 47L71 60L57 73", ACC, 6) + _m("m-ripple d0", ink("M47 42L39 78", ACC, 6)),
    "check": _m("m-pop", f'<circle cx="42" cy="58" r="22" fill="@green@" {EDGE}/><path d="M32 59L39.500 66.500L53 51" {st("@dark@", 6)}/>', (42, 58)),
    "alert": _m("m-pop", f'<path d="M42 37L64 75H20Z" fill="@ink@" stroke="@ink@" stroke-width="12.4" stroke-linejoin="round"/><path d="M42 37L64 75H20Z" fill="@red@" stroke="@red@" stroke-width="8.5" stroke-linejoin="round"/><path d="M42 48V61" {st(WHT, 6)}/><circle cx="42" cy="71.5" r="3.4" fill="@white@"/>', (42, 60)),
    "swirl": _m("m-spin", ink(_spiral(42, 58), ACC, 5), (42, 58)),
    "stars": _m("m-twinkle", _star(38, 60, 20), (38, 60)) + _m("m-twinkle d2", _star(64, 36, 10), (64, 36)),
    "cheer": _m("m-flash", _tick(26, 66, 17, 52) + _tick(45, 56, 41, 39), (44, 76)),
    "gasp": _m("m-pop", ink("M42 34V60", AMB, 8.5) + ink("M42 77V77.1", AMB, 8.5), (42, 60)),
    "link": _m("m-turn", ink("M42 40A18 18 0 1 1 24 58", ACC, 6), (42, 58)),
    # As the app's own Mute button, once pressed: a light disc, the microphone crossed out.
    "muted": _m("m-pop", f'<circle cx="42" cy="58" r="22" fill="@white@" {EDGE}/><rect x="37.500" y="45" width="9" height="15" rx="4.500" fill="@dark@"/><path d="M33.500 56C33.500 66.5 50.500 66.5 50.500 56M42 64.5V70" {st("@dark@", 3.2)}/>'
                f'<path d="M31 47L53 69" {st("@white@", 8)}/><path d="M31 47L53 69" {st("@dark@", 3.6)}/>', (42, 58)),
    "sleep": _m("m-drift", ink("M50 68H62L50 82H62", ACC, 4.6)) + _m("m-drift d2", ink("M20 36H40L20 58H40", ACC, 6)),
    "party": "".join(_m(f"m-fall d{i % 3}", f'<rect x="{x - 4.5}" y="{y - 3}" width="9" height="6" rx="2" transform="rotate({r} {x} {y})" fill="@{c}@"/>', (x, y)) for i, (x, y, c, r) in enumerate(_bits)),
}
# The Android key it presses, for a moment, over the touch point: a badge as those of "?", done and error, in the user's accent.
KEYS = {
    "back": f'<path d="M53 58H32M41 48.5L31.500 58L41 67.5" {st("@mark@", 5.4)}/>',
    "home": '<path d="M42 46.5L54 57.5H50.500V68H45V62H39V68H33.500V57.5H30Z" fill="@mark@" stroke="@mark@" stroke-width="3" stroke-linejoin="round"/>',
    "recents": f'<path d="M40 47.5H52.500V60" {st("@mark@", 4.4)}/><rect x="31" y="53" width="16" height="16" rx="3" fill="@mark@"/>',
    "notifications": '<path d="M42 46C36 46 34.500 50.5 34.500 55C34.500 60 32 61.5 32 64H52C52 61.5 49.500 60 49.500 55C49.500 50.5 48 46 42 46Z" fill="@mark@" stroke="@mark@" stroke-width="3" stroke-linejoin="round"/>'
                     f'<path d="M40 70.5H44" {st("@mark@", 4)}/>',
    "quick settings": f'<path d="M30.500 51.5H53.500M30.500 64.5H53.500" {st("@mark@", 4)}/><circle cx="47" cy="51.5" r="5" fill="@mark@"/><circle cx="37" cy="64.5" r="5" fill="@mark@"/>',
}
KEYS = {k: _m("m-pop", f'<circle cx="42" cy="58" r="22" fill="@accent@" {EDGE}/>{d}', (42, 58)) for k, d in KEYS.items()}
TEAR = _m("m-tear", '<path d="M78 144C78 144 71 153 71 158C71 166.5 85 166.5 85 158C85 153 78 144 78 144Z" fill="@rim@" stroke="@main@" stroke-width="1.6"/>')
# The screen's light on the belly, then the hands, then the laptop: they reach the keys behind its lid.
TYPING = ('<g transform="translate(122 165) scale(1 .3)"><circle r="44" fill="url(#p-glow)"/></g>'
          + "".join(f'<g transform="translate({x} 181) rotate({a})">' + _m(f"m-type d{i * 2}", arm(s, True)) + "</g>" for i, (s, x, a) in enumerate((("l", 63, -56), ("r", 181, 56)))) + LAPTOP)

# ---------------------------------------------------------------- poses
# arms: angle (0 hangs down, 90 straight out), then shoulder, then whether it is in front of the body.
REST_L, REST_R = (24, 60, 160, 0), (24, 183, 160, 0)


def pose(title, use, eye="open", mouth="smile", sign="", L=REST_L, R=REST_R, lean=0, squash=(1, 1), leaf=0, brow="", body="m-breathe",
         blink=True, tear=False, laptop=False, face=0, once=False, l="", r="", mouth_motion=""):
    return dict(title=title, use=use, eye=eye, mouth=mouth, sign=sign, L=L, R=R, lean=lean, squash=squash, leaf=leaf, brow=brow, body=body, blink=blink,
                tear=tear, laptop=laptop, face=face, once=once, l=l, r=r, mouth_motion=mouth_motion)


STATES = {
    "idle": pose("Idle", "The bubble rests", body="m-breathe m-slow"),
    "hello": pose("Hello", "The bubble appears", mouth="grin", sign="wave", L=(130, 58, 154, 0), l="m-wave", once=True),
    "listening": pose("Listening", "The microphone is open", eye="left", mouth="small", sign="sound", L=(158, 60, 154, 1), lean=-3, brow="up"),
    "thinking": pose("Thinking", "A turn works", eye="up", mouth="hum", sign="thought", R=(-124, 178, 180, 1), lean=2, r="m-tap"),
    "speaking": pose("Speaking", "An answer is read aloud", mouth="talk", sign="voice", R=(62, 184, 160, 0), r="m-swing", mouth_motion="m-talk"),
    "asking": pose("Asking", "It waits for the user", mouth="small", sign="ask", R=(138, 184, 158, 0), brow="up", lean=3, r="m-swing"),
    "acting": pose("Acting", "It taps on the phone", eye="left", mouth="smile", sign="touch", L=(146, 60, 152, 0), lean=-3, l="m-jab"),
    "working": pose("Working", "A command runs", eye="down", mouth="small", sign="code", laptop=True, L=None, R=None),
    "done": pose("Done", "The job is finished", eye="happy", mouth="smile", sign="check", L=(40, 60, 160, 0), R=(40, 183, 160, 0), body="m-hop", once=True, blink=False),
    "error": pose("Error", "Something failed", mouth="wobble", sign="alert", brow="worry", leaf=10, body="m-shake", once=True),
    "confused": pose("Confused", "It heard no words", eye="up", mouth="wobble", sign="swirl", R=(166, 190, 156, 1), brow="uneven", lean=-5, r="m-tap"),
    "tucked": pose("Tucked", "Half behind the edge", eye="peek", mouth="small", lean=-7, face=-18, L=(30, 60, 160, 0), body="m-peek"),
    "low": pose("Tucked, bottom", "Behind the bottom edge", mouth="", L=(180, 62, 170, 1), R=(180, 181, 170, 1), body="m-breathe m-slow"),
    "pressed": pose("Pressed", "A finger is on it", eye="squint", mouth="small", squash=(1.07, .9), L=(52, 58, 162, 0), R=(52, 185, 162, 0), body="", blink=False, leaf=8),
    "connecting": pose("Connecting", "Live voice opens", eye="left", mouth="small", sign="link", L=(52, 60, 160, 0), R=(40, 183, 160, 0), brow="up"),
    "muted": pose("Muted", "The microphone is off, live voice goes on", mouth="hum", sign="muted", L=(190, 58, 150, 1), R=(190, 185, 150, 1)),
    "sleepy": pose("Sleepy", "It waits to try again", eye="closed", mouth="small", sign="sleep", squash=(1.02, .97), leaf=16, L=(14, 60, 162, 0), R=(14, 183, 162, 0), body="m-breathe m-slow", blink=False),
    "happy": pose("Happy", "A new chat", eye="happy", mouth="grin", sign="stars", L=(112, 60, 160, 0), R=(112, 183, 160, 0), body="m-bounce", blink=False, l="m-swing", r="m-swing"),
    "excited": pose("Excited", "It is set up now", eye="squint", mouth="grin", sign="cheer", L=(138, 58, 154, 0), R=(138, 185, 154, 0), body="m-hop m-loop", blink=False),
    "celebrating": pose("Celebrating", "A long job is done", eye="happy", mouth="grin", sign="party", L=(136, 60, 158, 0), R=(136, 183, 158, 0), body="m-hop m-loop", blink=False, l="m-swing", r="m-swing"),
    "surprised": pose("Surprised", "The user broke in", eye="wide", mouth="oh", sign="gasp", L=(200, 72, 188, 1), R=(200, 172, 188, 1), brow="up", leaf=-8, once=True),
    "sad": pose("Sad", "No internet", eye="sad", mouth="frown", leaf=24, L=(12, 60, 162, 0), R=(12, 183, 162, 0), tear=True, body="m-breathe m-slow", blink=False),
}

# ---------------------------------------------------------------- motion
MOVES = {
    "m-breathe": ("pear-breathe 3.6s ease-in-out infinite", "0%,100%{transform:none}50%{transform:scale(1.012,.984)}"),
    "m-slow": ("", ""),
    "m-leaf": ("pear-leaf 5.4s ease-in-out infinite", "0%,100%{transform:rotate(-2deg)}50%{transform:rotate(3deg)}"),
    "m-blink": ("pear-blink 5.2s linear infinite", "0%,94%,100%{transform:none}96.5%,97.5%{transform:scaleY(.08)}"),
    "m-glance": ("pear-glance 11s ease-in-out infinite", "0%,44%,64%,100%{transform:none}48%,60%{transform:translateX(-2.600px)}"),
    "m-wave": ("pear-wave .7s ease-in-out 4", "0%,100%{transform:none}50%{transform:rotate(-20deg)}"),
    "m-swing": ("pear-swing 1.8s ease-in-out infinite", "0%,100%{transform:none}50%{transform:rotate(9deg)}"),
    "m-tap": ("pear-tap 1.6s ease-in-out infinite", "0%,60%,100%{transform:none}30%{transform:rotate(-6deg)}"),
    "m-jab": ("pear-jab 1.4s ease-in-out infinite", "0%,40%,100%{transform:translateY(-6px)}18%{transform:none}"),
    "m-talk": ("pear-talk .62s ease-in-out infinite", "0%,100%{transform:none}30%{transform:scale(1.05,.45)}65%{transform:scale(.95,.8)}"),
    "m-type": ("pear-type .44s ease-in-out infinite", "0%,100%{transform:none}50%{transform:rotate(6deg)}"),
    "m-hop": ("pear-hop .7s cubic-bezier(.3,0,.3,1) 1", "0%,100%{transform:none}18%{transform:scale(1.05,.93)}50%{transform:translateY(-8px) scale(.99,1.01)}82%{transform:scale(1.03,.96)}"),
    "m-loop": ("", ""),
    "m-bounce": ("pear-bounce 1.2s ease-in-out infinite", "0%,100%{transform:none}50%{transform:translateY(-5px)}"),
    "m-shake": ("pear-shake .5s ease-in-out 1", "0%,100%{transform:none}20%,60%{transform:translateX(-5px)}40%,80%{transform:translateX(5px)}"),
    "m-peek": ("pear-peek 7s ease-in-out infinite", "0%,70%,100%{transform:none}78%,90%{transform:translateX(-7px)}"),
    "m-pop": ("pear-pop .42s cubic-bezier(.3,1.5,.5,1) 1", "0%{transform:scale(0)}100%{transform:none}"),
    "m-flash": ("pear-flash 1.2s ease-in-out infinite", "0%,100%{opacity:.35;transform:scale(.88)}50%{opacity:1;transform:none}"),
    "m-ripple": ("pear-ripple 1.5s ease-in-out infinite", "0%,100%{opacity:.28}40%{opacity:1}"),
    "m-bar": ("pear-bar .9s ease-in-out infinite", "0%,100%{transform:scaleY(.45)}50%{transform:none}"),
    "m-ring": ("pear-ring 1.4s ease-out infinite", "0%,14%{transform:scale(.35);opacity:0}24%{opacity:1}100%{transform:none;opacity:0}"),
    "m-spin": ("pear-spin 6s linear infinite", "to{transform:rotate(360deg)}"),
    "m-turn": ("pear-turn 1.1s linear infinite", "to{transform:rotate(360deg)}"),
    "m-twinkle": ("pear-twinkle 1.8s ease-in-out infinite", "0%,100%{transform:scale(.7) rotate(-8deg)}50%{transform:none}"),
    "m-drift": ("pear-drift 3.2s ease-in-out infinite", "0%,100%{opacity:.35;transform:translate(3px,4px)}50%{opacity:1;transform:none}"),
    "m-fall": ("pear-fall 1.8s linear infinite", "0%{opacity:0;transform:translateY(-22px) rotate(-6deg)}25%,70%{opacity:1}100%{opacity:0;transform:translateY(26px) rotate(8deg)}"),
    "m-tear": ("pear-tear 2.8s ease-in infinite", "0%,20%{opacity:0;transform:none}30%{opacity:1}85%{opacity:1;transform:translateY(24px)}100%{opacity:0;transform:translateY(30px)}"),
}
FEET_AT = "121px 230px"
EASES = {"linear": (0, 0, 1, 1), "ease-in": (.42, 0, 1, 1), "ease-out": (0, 0, .58, 1), "ease-in-out": (.42, 0, .58, 1)}
WHOLE = ("hop", "bounce", "shake", "peek")
# From one state to the next: the arms turn for [ms]. The eyes shut to [shut] of their height in [face] ms, the face changes, and they open as fast.
CHANGE = dict(ms=340, ease=(.3, 1.4, .5, 1), face=90, shut=.06, lids=EASES["ease-in"])
EYES_AT = (121, 127)
# Docked left the pear is mirrored. These are not: each is turned back round its own middle, so it can be read.
UPRIGHT = dict(letter=121, laptop=122, sign=42, key=42)
READ = ("ask", "code", "check", "alert", "muted", "sleep", "swirl")


def css(used, scope=""):
    """Only the moves [used]. Every still picture, and one whose moves are off, is the pose itself."""
    out = [f"{scope}.m-breathe,{scope}.m-hop,{scope}.m-bounce,{scope}.m-shake,{scope}.m-peek{{transform-origin:{FEET_AT}}}", f"{scope}.m-leaf{{transform-origin:126px 67px}}"]
    out += [f"{scope}.{m}{{animation:{MOVES[m][0]}}}" for m in MOVES if m in used and MOVES[m][0]]
    out += [f"{scope}.m-slow{{animation-duration:4.8s}}"] * ("m-slow" in used) + [f"{scope}.m-loop{{animation-duration:1s;animation-iteration-count:infinite}}"] * ("m-loop" in used)
    out += [f"{scope}.d{i}{{animation-delay:-{i * .5 + .2:.1f}s}}" for i in range(3) if f"d{i}" in used]
    out += [f"@keyframes {MOVES[m][0].split()[0]}{{{MOVES[m][1]}}}" for m in MOVES if m in used and MOVES[m][1]]
    return "\n".join(out) + f"\n@media (prefers-reduced-motion:reduce){{{scope or 'svg '}*{{animation:none!important}}}}"


# ---------------------------------------------------------------- one picture
def limb(side, spec, motion):
    angle, x, y, front = spec
    return f'<g transform="translate({x} {y}) rotate({angle if side == "l" else -angle})">' + _m(motion or "still", arm(side, front, not hangs(side, spec))) + "</g>"


TURN = dict(l=.7, r=1.7, cheek_l=.3, cheek_r=1.9, mouth=1.2, letter=1)


def face(p):
    dx = p["face"]
    spots = ((94 + dx * TURN["l"], 126), (148 + dx * TURN["r"], 127))
    out = "".join(f'<g transform="translate({dx * TURN["cheek_" + s]:.1f} 0)">{c}</g>' for s, c in zip("lr", CHEEKS)) if dx else "".join(CHEEKS)
    for i, ((x, y), eye) in enumerate(zip(spots, eyes(p["eye"]))):
        out += f'<g transform="translate({x:.1f} {y})">' + (_m("m-blink", eye) if p["blink"] else eye)
        out += (f'<path d="{BROWS[p["brow"]][i]}" {st(FACE, 4)}/>' if p["brow"] else "") + "</g>"
    out += f'<g transform="translate({121 + dx * TURN["mouth"]:.1f} 151)">' + (_m(p["mouth_motion"], MOUTHS[p["mouth"]]) if p["mouth_motion"] else MOUTHS.get(p["mouth"], "")) + "</g>"
    return out


GLANCES = ("idle", "low")


def draw(name):
    p = STATES[name]
    arms = [(s, p[s.upper()], p[s]) for s in "lr" if p[s.upper()]]
    back = "".join(limb(s, a, m) for s, a, m in arms if not a[3])
    front = "".join(limb(s, a, m) for s, a, m in arms if a[3])
    sx, sy = p["squash"]
    lean = f'rotate({p["lean"]} 121 230)' if p["lean"] else f"translate({121 - 121 * sx:.2f} {230 - 230 * sy:.2f}) scale({sx} {sy})" if p["squash"] != (1, 1) else ""
    letter = "" if p["laptop"] else f'<g transform="translate({p["face"]} 0)">{LETTER}</g>' if p["face"] else LETTER
    inside = (f'<g id="arms-back">{back}</g>' if back else "") + f'<g id="sprout"><g transform="rotate({p["leaf"]} 126 67)">{_m("m-leaf", SPROUT)}</g></g><g id="body">{TORSO}</g><g id="letter">{letter}</g>'
    inside += f'<g id="face">{face(p)}{TEAR if p["tear"] else ""}</g>' + (f'<g id="arms-front">{front}</g>' if front else "")
    inside = f'<g transform="{lean}">{inside}</g>' if lean else inside
    whole = f'<g id="feet">{FEET}</g>{inside}'
    # Off the ground the feet go along; on it they stand still while the body breathes.
    pear = _m(p["body"], whole) if any(m in p["body"] for m in WHOLE) else f'<g id="feet">{FEET}</g>' + (_m(p["body"], inside) if p["body"] else inside)
    if p["laptop"]:
        pear += f'<g id="laptop">{TYPING}</g>'
    if name in GLANCES:
        pear = pear.replace('class="look"', 'class="look m-glance"')
    sign = f'<g id="sign">{SIGNS[p["sign"]]}</g>' if p["sign"] else ""
    return pear + sign


def paint(svg, colours=COLOURS):
    return re.sub(r"@(\w+)@", lambda m: colours[m[1]], svg)


def page_css():
    """What only the live pear has: the way from one pose to the next, and what stays readable when it is mirrored."""
    curve = lambda name: "cubic-bezier(" + ",".join(map(str, CHANGE[name])) + ")"
    back = lambda names, x: ",".join(f".left {n}" for n in names) + f"{{transform:scaleX(-1);transform-origin:{x}px 0}}"
    return "\n".join([f'.pear .turn,.pear .lean,.pear .leaf,.pear .shift{{transition:transform {CHANGE["ms"]}ms {curve("ease")}}}',
                      f'.pear .eyes{{transform-origin:{EYES_AT[0]}px {EYES_AT[1]}px;transition:transform {CHANGE["face"]}ms {curve("lids")}}}.pear.swap .eyes{{transform:scaleY({CHANGE["shut"]})}}',
                      back([".keep"], UPRIGHT["letter"]), back([".prop"], UPRIGHT["laptop"]), back([f"[data-sign={k}]" for k in READ], UPRIGHT["sign"]), back(["[data-key]"], UPRIGHT["key"])]) + "\n"


def moves_in(svg):
    return {c for cs in re.findall(r'class="([^"]+)"', svg) for c in cs.split()}


def defs(svg, clip=True):
    text = svg + TORSO * clip
    return "<defs>" + "".join(f'<clipPath id="{i}"><path d="{d}"/></clipPath>' for i, d in (("p-clip", SHAPE), ("p-leaf-clip", LEAF)) if f"#{i})" in text) + "".join(g for i, g in SHADES.items() if f"#{i})" in text) + "</defs>"


def picture(title, box, inner, style=""):
    w, h = box
    return paint(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">\n<title>{title}</title>\n'
                 + (f"<style>\n{style}\n</style>\n" if style else "") + inner + "\n</svg>\n")


def plain(inner):
    """The layers' names are unique in a state's own picture only."""
    return re.sub(r' id="(?!p-)[^"]+"', "", inner)


def sheet(animated):
    cols, cw, ch = 5, 256, 282
    same = {"p-torso": TORSO, "p-sprout": SPROUT, "p-letter": LETTER, "p-feet": FEET}

    def shared(svg):
        for i, part in same.items():
            svg = svg.replace(part, f'<use href="#{i}"/>')
        return svg
    body = "".join(f'<g transform="translate({(i % cols) * cw + 8} {(i // cols) * ch + 6})">{shared(plain(draw(n)))}'
                   f'<text x="121" y="258" text-anchor="middle" font-family="Chakra Petch,system-ui,sans-serif" font-weight="600" font-size="17" fill="#7d8a9c">{p["title"]}</text></g>'
                   for i, (n, p) in enumerate(STATES.items()))
    rows = -(-len(STATES) // cols)
    return picture(f"Pear, all {len(STATES)} states", (cols * cw, rows * ch), defs(body + "".join(same.values())).replace("</defs>", "".join(f'<g id="{i}">{part}</g>' for i, part in same.items()) + "</defs>") + body, css(moves_in(body)) if animated else "")


def parts():
    """Exactly the parts the states are drawn with."""
    cells = [("Body", TORSO, 121, 142, .62), ("Stem and leaf", SPROUT, 146, 42, 1), ("Letter", LETTER, 121, 186, 2.2), ("Foot", f'<path d="{FOOT}" fill="url(#p-foot)" stroke="@ink@" stroke-width="2"/>', 0, -4, 2),
             ("Arm, left", arm("l"), 0, 18, 1.7), ("Arm, right", arm("r"), 0, 18, 1.7), ("Hand, in front", arm("l", True), 0, 14, 1.7), ("Laptop", LAPTOP, 122, 192, .9)]
    cells += [(f"Eyes, {k}", "".join(f'<g transform="translate({x} 0)">{e}</g>' for x, e in zip((-20, 20), eyes(k))), 0, 0, 1.25) for k in ("open", "left", "up", "down", "wide", "happy", "closed", "squint", "sad", "peek")]
    cells += [(f"Brows, {k}", "".join(f'<g transform="translate({x} 27)"><path d="{d}" {st(FACE, 4)}/></g>' for x, d in zip((-20, 20), v)), 0, 0, 1.25) for k, v in BROWS.items()]
    cells += [(f"Mouth, {k}", m, 0, 3, 2) for k, m in MOUTHS.items()]
    at = {"wave": (30, 102), "sound": (30, 92), "touch": (22, 110), "party": (121, 100), "code": (43, 60)}
    cells += [(f"Sign, {k}", s, *at.get(k, (43, 59)), .5 if k == "party" else 1.1) for k, s in SIGNS.items()]
    cells += [(f"Key, {k}", s, 42, 58, 1.1) for k, s in KEYS.items()]
    cols, cw, ch = 8, 150, 140
    body = "".join(f'<g transform="translate({(i % cols) * cw + cw / 2:.0f} {(i // cols) * ch + 60})"><g transform="scale({k}) translate({-x} {-y})">{s}</g>'
                   f'<text y="68" text-anchor="middle" font-family="Chakra Petch,system-ui,sans-serif" font-weight="600" font-size="12.5" fill="#7d8a9c">{t}</text></g>' for i, (t, s, x, y, k) in enumerate(cells))
    return picture("Pear, its parts", (cols * cw, -(-len(cells) // cols) * ch), defs(body) + body)


def rig():
    """Every part once, for the page's live pear: a change of state turns the arms and swaps the face."""
    layer = lambda kind, items: "".join(f'<g class="opt" data-{kind}="{k}">{v}</g>' for k, v in items)
    shift = lambda share, svg: f'<g class="shift" data-share="{TURN[share]}">{svg}</g>'
    eye = "".join(shift("lr"[i], f'<g transform="translate({x} {y})">' + layer("eye", [(k, _m("m-blink", eyes(k)[i])) for k in ("open", "left", "up", "down", "wide", "happy", "closed", "squint", "sad", "peek")])
                  + layer("brow", [(k, f'<path d="{v[i]}" {st(FACE, 4)}/>') for k, v in BROWS.items()]) + "</g>") for i, (x, y) in enumerate(((94, 126), (148, 127))))
    limbs = lambda where: "".join(f'<g class="limb {where} {s}"><g class="turn"><g class="move">{arm(s, where == "front")}</g></g></g>' for s in "lr")
    inner = (f'<g class="hop"><g class="feet">{FEET}</g><g class="lean"><g class="breath">{limbs("back")}<g class="leaf"><g class="m-leaf">{SPROUT}</g></g>{TORSO}<g class="shift" data-share="1"><g class="keep">{LETTER}</g></g>'
             f'{shift("cheek_l", CHEEKS[0])}{shift("cheek_r", CHEEKS[1])}<g class="eyes">{eye}</g>{shift("mouth", f'<g transform="translate(121 151)"><g class="mouth">{layer("mouth", MOUTHS.items())}</g></g>')}<g class="opt" data-tear="1">{TEAR}</g>{limbs("front")}</g></g></g>'
             f'<g class="opt prop" data-laptop="1">{TYPING}</g>' + layer("sign", SIGNS.items()) + layer("key", KEYS.items()))
    return defs(inner) + inner


def live(svg):
    """For the page: colours by name, so its swatches can change them."""
    svg = re.sub(r'(fill|stroke|stop-color)="@(\w+)@"', lambda m: f'style="{m[1]}:var(--pear-{m[2]})"', svg)
    svg = re.sub(r'style="([^"]+)"([^<>]*?) style="([^"]+)"', r'style="\1;\3"\2', svg)
    return paint(re.sub(r'style="([^"]+)"([^<>]*?) style="([^"]+)"', r'style="\1;\3"\2', svg))


# ---------------------------------------------------------------- the app's file
# The states the bubble can show (docs/pear-assistant-plan.md); the others are design only, and not shipped.
ROOM = (-60, 360)


def tracks(frames):
    """A movement as numbers over its time from 0 to 1, each by itself: where it is, how far turned, how wide, tall and solid."""
    still, out = dict(x=0, y=0, turn=0, wide=1, tall=1, alpha=1), {}
    for whens, what in re.findall(r"([^{}]+)\{([^{}]*)\}", frames):
        values = {}
        for prop, value in re.findall(r"(transform|opacity):([^;]+)", what):
            if prop == "opacity":
                values["alpha"] = float(value)
                continue
            values |= {k: v for k, v in still.items() if k != "alpha"}
            for does, numbers in re.findall(r"(\w+)\(([^)]*)\)", value):
                n = [float(x) for x in re.findall(r"-?(?:\d+\.?\d*|\.\d+)", numbers)]
                values |= {"translate": lambda: dict(x=n[0], y=n[1]), "translateX": lambda: dict(x=n[0]), "translateY": lambda: dict(y=n[0]), "rotate": lambda: dict(turn=n[0]),
                           "scale": lambda: dict(wide=n[0], tall=n[-1]), "scaleY": lambda: dict(tall=n[0])}[does]()
        for when in whens.split(","):
            at = 1.0 if when == "to" else round(float(when.rstrip("%")) / 100, 4)
            for k, v in values.items():
                out.setdefault(k, {})[at] = v
    # Where a movement does not say how it starts or ends, that is the pose itself.
    return {k: [[at, v] for at, v in sorted(({0.0: still[k], 1.0: still[k]} | line).items())] for k, line in out.items() if set(line.values()) != {still[k]}}


def movement(name):
    """[name] is a move of MOVES, "-slow" for one at rest, "-loop" for one that goes on and on."""
    base, _, way = name.partition("-")
    css_time, frames = MOVES["m-" + base]
    seconds, ease, times = re.fullmatch(r"\S+ ([\d.]+)s (\S+) (\S+)", css_time).groups()
    curve = EASES.get(ease) or tuple(float(x) for x in ease[len("cubic-bezier("):-1].split(","))
    return dict(ms={"slow": 4800, "loop": 1000}.get(way) or round(float(seconds) * 1000), times=0 if times == "infinite" or way == "loop" else int(times), ease=curve,
                **(dict(whole=True) if base in WHOLE else {}), tracks=tracks(frames))


class Pieces:
    """What moves by itself is a picture of its own, once each, with the shades it needs and room around it."""

    def __init__(self):
        self.svg = {}

    def add(self, name, svg):
        box = f"{ROOM[0]} {ROOM[0]} {ROOM[1]} {ROOM[1]}"
        inner = "".join(self.clean(el) for el in ET.fromstring(f"<g>{svg}</g>"))
        text = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{box}">' + (defs(inner, clip=False) if "url(#" in inner else "") + inner + "</svg>"
        same = next((k for k, v in self.svg.items() if v == text), None)
        assert same or name not in self.svg, name
        return same or self.svg.setdefault(name, text) and name

    @staticmethod
    def clean(el):
        for e in el.iter():
            for a in ("class", "style"):
                e.attrib.pop(a, None)
        return ET.tostring(el, encoding="unicode").replace(" />", "/>")

    def loose(self, name, svg):
        """A sign or the laptop, in the order it is drawn: what moves by itself, and what stands still between."""
        out, still = [], ""

        def flush():
            nonlocal still
            if still:
                out.append(dict(piece=self.add(f"{name}-{len(out) + 1}", still)))
                still = ""
        for el in ET.fromstring(f"<g>{svg}</g>"):
            spot = re.fullmatch(r"translate\((\S+) (\S+)\) rotate\((\S+)\)", el.get("transform", ""))
            inner = el[0] if spot else el
            named = inner.get("class", "").split()
            if not named:
                still += ET.tostring(el, encoding="unicode")
                continue
            flush()
            part = dict(piece=self.add(f"{name}-{len(out) + 1}", "".join(ET.tostring(e, encoding="unicode") for e in inner)), move=named[0][2:])
            if spot:
                part |= dict(zip(("x", "y", "turn"), map(number, spot.groups())))
            origin = re.findall(r"[\d.]+", inner.get("style", ""))
            part |= dict(round=[number(v) for v in origin]) if origin else {}
            ahead = [round((int(c[1]) * .5 + .2) * 1000) for c in named[1:] if re.fullmatch(r"d\d", c)]
            out.append(part | (dict(ahead=ahead[0]) if ahead else {}))
        flush()
        return out


def number(text):
    return int(text) if float(text) == int(float(text)) else float(text)


def app_file():
    """The pear for the app: its pieces as small pictures, the poses of its states, and the movements they use."""
    used = lambda key: [k for k in dict.fromkeys(p[key] for p in STATES.values()) if k]
    pieces = Pieces()
    for name, svg in (("feet", FEET), ("torso", TORSO), ("sprout", SPROUT), ("letter", LETTER), ("cheek-l", CHEEKS[0]), ("cheek-r", CHEEKS[1])):
        pieces.add(name, svg)
    limbs = {}
    for side in "lr":
        for front in (False, True):
            limbs[side, front, True] = pieces.add(("hand-" if front else "arm-") + side, arm(side, front))
    limbs["r", False, False] = pieces.add("arm-r-down", arm("r", shine=False))
    glancing, faces = {STATES[n]["eye"] for n in GLANCES}, {}
    for kind in used("eye"):
        pair = eyes(kind)
        if kind in glancing:
            white, look = pair[0][:pair[0].index('<g class="look">')], pair[0][pair[0].index('<g class="look">'):]
            faces[kind] = [dict(piece=pieces.add(f"eye-{kind}", white), look=pieces.add(f"look-{kind}", look))] * 2
        else:
            faces[kind] = [dict(piece=pieces.add(f"eye-{kind}-{s}", e)) for s, e in zip("lr", pair)]
    states = {}
    for name, p in STATES.items():
        arms = [dict(piece=limbs[s, bool(a[3]), not hangs(s, a)], x=a[1], y=a[2], turn=a[0] if s == "l" else -a[0], front=bool(a[3]), move=p[s][2:]) for s, a in (("l", p["L"]), ("r", p["R"])) if a]
        body = p["body"].replace(" m-", "-").removeprefix("m-")
        full = dict(eyes=p["eye"], brows=p["brow"], mouth=p["mouth"], sign=p["sign"], lean=p["lean"], wide=p["squash"][0], tall=p["squash"][1], leaf=p["leaf"], face=p["face"], body=body,
                    talk=p["mouth_motion"][2:], blink=p["blink"], glance=name in GLANCES, tear=p["tear"], laptop=p["laptop"], arms=[{k: v for k, v in a.items() if v not in ("", False)} for a in arms])
        states[name] = {k: v for k, v in full.items() if v not in ("", False, 0, []) and not (k in ("wide", "tall") and v == 1)}
    data = dict(
        room=ROOM, colours={**FIXED, **BODY}, places=dict(eyes=((94, 126), (148, 127)), lids=EYES_AT, mouth=(121, 151), leaf=(126, 67), feet=(121, 230)), shares=TURN, change=CHANGE,
        upright=dict(letter=UPRIGHT["letter"], laptop=UPRIGHT["laptop"], key=UPRIGHT["key"], signs={k: UPRIGHT["sign"] for k in used("sign") if k in READ}),
        eyes=faces, brows={k: [dict(piece=pieces.add(f"brow-{k}-{s}", f'<path d="{d}" {st(FACE, 4)}/>')) for s, d in zip("lr", BROWS[k])] for k in used("brow")},
        mouths={k: dict(piece=pieces.add(f"mouth-{k}", MOUTHS[k])) for k in used("mouth")}, signs={k: pieces.loose(f"sign-{k}", SIGNS[k]) for k in used("sign")},
        keys={k.title().replace(" ", ""): pieces.loose("key-" + k.replace(" ", "-"), v) for k, v in KEYS.items()}, laptop=pieces.loose("laptop", TYPING), tear=pieces.loose("tear", TEAR), states=states)
    named = set()

    def look(v, key=""):
        for k, x in v.items() if isinstance(v, dict) else ((key, x) for x in v) if isinstance(v, (list, tuple)) else ():
            look(x, k)
        if isinstance(v, str) and key in ("move", "body", "talk"):
            named.add(v)
    look(data)
    data["moves"] = {m: movement(m) for m in sorted(named | {"leaf", "blink", "glance"})}
    data["pieces"] = pieces.svg
    # One line for each thing, so that a change of the drawing shows as what it is.
    lines = lambda v: "{\n" + ",\n".join(f"    {json.dumps(k)}: {json.dumps(x)}" for k, x in v.items()) + "\n  }"
    return "{\n" + ",\n".join(f"  {json.dumps(k)}: {lines(v) if k in ('moves', 'states', 'pieces', 'signs', 'keys') else json.dumps(v)}" for k, v in data.items()) + "\n}\n"


# What a user may pick or type: the presets, the themes' and builds' own accents, and the hard ones. The app does ramp() again
# for whatever is picked; its test holds it to these.
PICKED = ("#ff6b2c", "#ffb020", "#9bd447", "#43d9a3", "#4fb3ff", "#7c83ff", "#b67cff", "#ff5c8a", "#b4470c", "#b0a99a", "#757167", "#9c85c9", "#6e5aa0",
          "#000000", "#ffffff", "#808080", "#1a237e", "#ffff00", "#00ff00", "#0000ff", "#ff0000")


# ---------------------------------------------------------------- the small icon
def icon():
    """The assistant among the app's other icons: the same outline and leaf in one colour, on their grid of 24."""
    body, leaf = bake(OUTLINE, .0246, .0232, -4.0, -1.55), bake(LEAF, .128, .122, -3.6, -1.35)
    return (f'<path d="{body}" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round"/><path d="M11.900 7C11.900 5.300 11.500 4.300 10.300 3.500" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"/>'
            f'<path d="{leaf}" fill="currentColor"/><path d="M8.900 13V14.600M13.500 13V14.600" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round"/>')


# ---------------------------------------------------------------- all files
def files():
    """Every file this draws, by its place."""
    out = {HERE / "all" / "pear-sheet-animated.svg": sheet(True), HERE / "all" / "pear-sheet-v2.svg": sheet(False), HERE / "all" / "pear-parts-v2.svg": parts(), APP: app_file(),
           HERE / "all" / "pear-icon.svg": f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="24" height="24">\n<title>Pear, the small icon</title>\n{icon()}\n</svg>\n',
           ACCENTS: "{\n" + ",\n".join(f"  {json.dumps(a)}: {json.dumps(ramp(a))}" for a in PICKED) + "\n}\n"}
    for name, p in STATES.items():
        inner = draw(name)
        out[HERE / "states" / f"pear-{name}.svg"] = picture(f'Pear, {p["title"]}', (240, 240), defs(inner) + "\n" + inner, css(moves_in(inner)))
    page = PAGE.read_text()
    data = {k: {n: v for n, v in p.items() if v not in ("", None, False)} for k, p in STATES.items()}
    for mark, new in (("rig", live(rig())), ("states", "const STATES = " + json.dumps(data) + ", FACE_MS = " + str(CHANGE["face"]) + ";"), ("moves", css(set(MOVES) | {"d0", "d1", "d2"}, ".pear ").replace("\n@media", "\n" + page_css() + "@media")),
                      ("icon", "const PEAR_ICON = " + json.dumps(icon()) + ";"), ("colours", ":root{" + "".join(f"--pear-{k}:{v};" for k, v in COLOURS.items()) + "}")):
        page, n = re.subn(rf"(/\*|<!--)pear:{mark}(\*/|-->).*?\1/pear:{mark}\2", lambda m: f"{m[1]}pear:{mark}{m[2]}{new}{m[1]}/pear:{mark}{m[2]}", page, flags=re.S)
        assert n == 1, mark
    return out | {PAGE: page}


def main():
    drawn = files()
    if "--check" in sys.argv[1:]:
        old = [str(f.relative_to(HERE.parents[1])) for f, text in drawn.items() if not f.exists() or f.read_text() != text]
        sys.exit("The pear's drawing changed and these files did not follow. Run: python3 design/bubble/build.py\n  " + "\n  ".join(old) if old else 0)
    for f, text in drawn.items():
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text)


if __name__ == "__main__":
    main()
