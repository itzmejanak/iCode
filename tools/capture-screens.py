#!/usr/bin/env python3
"""Keeps the pictures of iCode's pages up to date, in a repository of their own.

    tools/capture-screens.py                              every page in every theme
    tools/capture-screens.py settings/assistant/voice     one page, or a whole folder, in every theme
    tools/capture-screens.py light amoled/settings        one theme, or a folder of it
    tools/capture-screens.py settings/assistant/voice/try-it/heard …
    tools/capture-screens.py --now …                      while the phone is used too
    tools/capture-screens.py --check                      every page has a picture, and every document's link one that exists

The pictures go to https://github.com/itzmejanak/iCodeScreens, cloned into screens/, which git ignores here:

    git clone https://github.com/itzmejanak/iCodeScreens.git screens

This tool writes the galleries there too. It commits and pushes nothing.

A picture is theme/domain/category/page/state, and theme/domain/category/page/group/state where a page has many. The
themes are dark and amoled, both Graphite with the accent Lime, and light with the release's accent, all without border
lines. The domains are those of the code (ui/screens, RouteGroup) and the design kit, each with a list in tools/screens, which gives every
state in every theme:

    [category/page/group] Route
    state | fixture | look | steps

The fixture is one of app/src/debug/.../capture, the look is empty or large, and a step is `tap x y` or
`swipe x y x y` in dp on a phone 360 dp wide, `type words`, `back` or `wait seconds`. What is empty can be left out.

Each picture is a window of its own over the debug app's fixtures: a tap changes nothing, no microphone opens, nothing
moves, and the status bar and what other apps float over the page are left out. What floats is over a blurred page. So a
page that did not change gives the same file again. The user's own iCode windows stay as they are. It starts only on a
phone left alone for a minute and stops as soon as someone touches it; with --now it does neither, and takes a picture
again that someone touched or another app covered. It taps only while its own page is in front, and brings back the app
that was there. The debug build has to be installed already.
"""
import io, re, struct, subprocess, sys, tempfile, time, zlib
from pathlib import Path

try:
    from PIL import Image, ImageChops
except ImportError:  # --check goes without it
    Image = None

ROOT = Path(__file__).resolve().parent.parent
LISTS = ROOT / "tools" / "screens"
SCREENS = ROOT / "screens"
ROUTES = ROOT / "app" / "src" / "main" / "java" / "dev" / "icode" / "mobile" / "navigation" / "Route.kt"
LINK = re.compile(r"raw\.githubusercontent\.com/itzmejanak/iCodeScreens/main/([\w/-]+)\.webp")
THEMES = {"dark": "Dark", "light": "Light", "amoled": "AMOLED"}
COVER = "entry/home/launcher/default"  # stands for a theme in the front page
DOMAINS = ("entry", "workspace", "tools", "settings", "recovery", "kit")
CODE = "https://github.com/itzmejanak/iCode"
APP = "dev.icode.mobile.debug"
ACTIVITY = f"{APP}/dev.icode.mobile.MainActivity"
FLAGS = "0x18800000"  # new task, always another one, not among the recent apps
IDLE_MILLIS = 60_000
TRIES = 8
WIDTH = 720
COLUMNS = 4
# When this tool touched the phone last: its own touch does not count as someone's.
MINE = Path(tempfile.gettempdir()) / "icode-capture-screens"


class Stopped(Exception):
    """Why the pictures end here."""


class Disturbed(Stopped):
    """Someone touched the phone, or another app came: with --now, the picture is taken again."""


def adb(*words, binary=False):
    out = subprocess.run(["adb", *words], capture_output=True, timeout=30).stdout
    return out if binary else out.decode(errors="replace")


def shell(command):
    return adb("shell", command)


def idle():
    """Milliseconds since the phone's last touch or key."""
    queue = shell("dumpsys input | grep -A12 RecentQueue")
    if "RecentQueue" not in queue:
        sys.exit("No phone answers.")
    # A window that came to the front is in the queue too, and is nobody's touch.
    ages = re.findall(r"(?:Motion|Key)Event.*?age=(\d+)", queue)
    return int(ages[-1]) if ages else IDLE_MILLIS * 60


def front():
    found = re.search(r"u\d+ (\S+?)/(\S+) t(\d+)", shell("dumpsys activity activities | grep -m1 topResumedActivity"))
    return (found[1], int(found[3])) if found else ("", 0)


def touched_by_others(since):
    """Whether a touch is younger than this tool's last one, at [since]."""
    now = time.time()
    return idle() + 1_200 < (now - since) * 1000


class Shot:
    """One picture: where it is kept, and how the page gets there."""

    def __init__(self, theme, place, route, line):
        name, self.fixture, self.look, self.steps = ([w.strip() for w in line.split("|")] + [""] * 3)[:4]
        self.theme, self.state = theme, f"{place}/{name}"
        self.path = f"{theme}/{self.state}"
        parts = self.state.split("/")
        self.domain, self.category, self.page = parts[0], parts[1], "/".join([theme] + parts[:3])
        self.group, self.name, self.route = "/".join(parts[3:-1]), name, route

    @property
    def file(self):
        return SCREENS / f"{self.path}.webp"


def read_lists():
    shots = []
    for domain in DOMAINS:
        place = route = ""
        for line in (LISTS / f"{domain}.txt").read_text().splitlines():
            if head := re.fullmatch(r"\[([a-z-]+(?:/[a-z-]+){1,2})\] (\w+)", line):
                place, route = f"{domain}/{head[1]}", head[2]
            elif line.strip() and not line.startswith("#"):
                shots += [Shot(theme, place, route, line) for theme in THEMES]
    paths = [s.path for s in shots]
    assert len(paths) == len(set(paths)), f"Twice in tools/screens: {[p for p in set(paths) if paths.count(p) > 1]}"
    return sorted(shots, key=lambda s: list(THEMES).index(s.theme))


class Phone:
    """The connected phone, while nobody else uses it."""

    def __init__(self, now):
        self.now = now
        self.acted = float(MINE.read_text()) if MINE.exists() else 0.0
        if not now and idle() < IDLE_MILLIS and (not self.acted or touched_by_others(self.acted)):
            sys.exit("The phone is in use: nothing was started.")
        if APP not in shell(f"pm list packages {APP}"):
            sys.exit("Install the debug build first.")
        self.touch()
        self.before = front()
        self.task = 0
        self.scale = int(re.findall(r"density: (\d+)", shell("wm density"))[-1]) / 160
        bar = re.search(r"type=statusBars frame=\[0,0\]\[\d+,(\d+)\]", shell("dumpsys window displays | grep statusBars"))
        self.bar = int(bar[1]) if bar else 0

    def touch(self):
        self.acted = time.time()
        MINE.write_text(str(self.acted))

    def alone(self):
        if touched_by_others(self.acted):
            raise Disturbed("someone uses the phone")
        if front()[1] != self.task:
            raise self.gone()

    def gone(self):
        """Why the page is not in front, though nobody touched the phone: it crashed, unless another app came."""
        died = [w for w in shell("logcat -d -b crash -v epoch -t 80").splitlines() if f"Process: {APP}," in w and float(w.split()[0]) >= self.acted_on_phone]
        return Stopped("iCode crashed on this page: adb logcat -d -b crash") if died else Disturbed("another app came to the front")

    def close(self):
        if self.task:
            shell(f"am stack remove {self.task}")
        self.task = 0

    def look(self):
        # iCode draws the picture itself (CapturePicture.kt), and it is packed on the phone: whole, it takes a second over the cable.
        raw = zlib.decompress(adb("exec-out", f"am broadcast -a dev.icode.mobile.PICTURE -p {APP} > /dev/null; run-as {APP} cat cache/picture | gzip -1", binary=True), 31)
        wide, tall = struct.unpack("<II", raw[:8])
        return Image.frombuffer("RGBA", (wide, tall), raw[len(raw) - wide * tall * 4:], "raw", "RGBA", 0, 1).convert("RGB").crop((0, self.bar, wide, tall))

    def still(self):
        """The page once two looks at it are the same: everything is drawn."""
        last = self.look()
        for _ in range(8):
            time.sleep(0.25)
            now = self.look()
            if now.tobytes() == last.tobytes():
                break
            last = now
        return last

    def do(self, step):
        what, *rest = step.split()
        if what == "wait":
            time.sleep(float(rest[0]))
            return
        self.alone()
        if what in ("tap", "swipe"):
            shell(f"input {what} " + " ".join(str(round(float(p) * self.scale)) for p in rest) + (" 300" if what == "swipe" else ""))
        elif what == "type":
            shell("input text " + "%s".join(rest))
        elif what == "back":
            shell("input keyevent KEYCODE_BACK")
        else:
            sys.exit(f"No such step: {step}")
        self.touch()
        time.sleep(0.7)

    def picture(self, shot):
        for _ in range(TRIES if self.now else 1):
            try:
                return self.take(shot)
            except Disturbed as why:
                self.close()
                last = why
        raise last

    def take(self, shot):
        if self.now:
            self.touch()
        elif touched_by_others(self.acted):
            raise Stopped("someone uses the phone")
        self.acted_on_phone = float(shell("date +%s.%N") or 0)
        extras = f"--es capture_route {shot.route} --ez capture true --es capture_theme {shot.theme}"
        extras += (f" --es capture_case {shot.fixture}" if shot.fixture else "") + (f" --es capture_look {shot.look}" if shot.look else "")
        shell(f"am start -W -n {ACTIVITY} -f {FLAGS} {extras}")
        app, self.task = front()
        if app != APP:
            self.task = 0
            raise self.gone()
        time.sleep(0.8)
        for step in filter(None, (s.strip() for s in shot.steps.split(";"))):
            self.do(step)
        shown = self.still()
        self.alone()
        self.close()
        return shown

    def leave(self):
        self.close()
        app = self.before[0]
        if app and front()[0] != app:
            page = shell(f"cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER {app}").split()
            if page and "/" in page[-1]:
                shell(f"am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n {page[-1]} -f 0x10200000")


def same(old, new):
    """Whether nothing changed but, at most, a text cursor that blinks."""
    if old.size != new.size:
        return False
    box = ImageChops.difference(old, new).convert("L").point(lambda v: 255 if v > 24 else 0).getbbox()
    return box is None or (box[2] - box[0] <= 6 and box[3] - box[1] <= 40)


def keep(shown, file):
    """Writes the picture; says whether it is another than before."""
    out = io.BytesIO()
    shown.resize((WIDTH, round(shown.height * WIDTH / shown.width)), Image.LANCZOS).save(out, "WEBP", quality=85, method=6)
    if file.exists() and same(Image.open(file).convert("RGB"), Image.open(out).convert("RGB")):
        return False
    file.parent.mkdir(parents=True, exist_ok=True)
    file.write_bytes(out.getvalue())
    return True


def words(name):
    return name.replace("-", " ").capitalize()


def cells(items):
    """A table of pictures with their names under them; each item is a name, a picture and where a tap leads."""
    out = ["<table>"]
    for i in range(0, len(items), COLUMNS):
        out.append("<tr>" + "".join(f'<td align="center" valign="top"><a href="{to}"><img src="{src}" alt="{name}" width="200"></a><br>{name}</td>' for name, src, to in items[i:i + COLUMNS]) + "</tr>")
    return "\n".join(out + ["</table>", "", ""])


def grouped(shots, key):
    """The shots under each value of [key], in the order of the lists."""
    out = {}
    for shot in shots:
        out.setdefault(key(shot), []).append(shot)
    return out


def taken_from():
    git = lambda *w: subprocess.run(["git", "-C", str(ROOT), *w], capture_output=True, text=True).stdout.strip()
    version = re.search(r'versionName\s*=\s*"([^"]+)"', (ROOT / "app" / "build.gradle.kts").read_text())
    commit = git("rev-parse", "HEAD")
    more = " and the work after it" if git("status", "--porcelain", "--", "app/src/main") else ""
    return f"iCode {version[1] if version else ''} at [`{commit[:8]}`]({CODE}/commit/{commit}){more}, {time.strftime('%Y-%m-%d')}"


def drop_old(shots):
    """Takes away the pictures, and then the folders, that no list names any more."""
    files = {s.file for s in shots}
    for top in (f for f in SCREENS.iterdir() if f.is_dir() and f.name != ".git"):
        for old in top.rglob("*.webp"):
            if old not in files:
                old.unlink()
        for folder in sorted([top, *(f for f in top.rglob("*") if f.is_dir())], reverse=True):
            if not any(folder.rglob("*.webp")):
                (folder / "README.md").unlink(missing_ok=True)
                folder.rmdir()


def galleries(shots, changed):
    """The README of every page, with all its states, of every theme, with all pages, and the one in front."""
    drop_old(shots)
    themes = grouped([s for s in shots if s.file.exists()], lambda s: s.theme)
    for theme, of in themes.items():
        gallery(theme, of, changed, [t for t in themes if t != theme])
    (SCREENS / "README.md").write_text("\n".join([
        "# iCode screens\n",
        f"What [iCode]({CODE}) looks like now: its pages, sheets and states, taken on a phone, in each of its themes. What they show is sample data.\n",
        cells([(THEMES[t], f"{t}/{COVER}.webp", f"{t}/README.md") for t in themes]),
        "## How it is kept\n\n"
        "`theme/domain/category/page/group/state`, as in the app's code. Dark and AMOLED are the variant Graphite with the accent Lime, light has iCode's own; border lines are off. "
        f"`tools/capture-screens.py` in [iCode]({CODE}) takes the pictures and writes these pages from the lists in `tools/screens`, so change them there. "
        "A picture is replaced when its page changes; its history shows how it looked before.\n",
    ]))


def gallery(theme, shots, changed, others):
    """One theme: all its pages, and the README of each. A page leads to itself in the [others]."""
    front_page = [f"# {THEMES[theme]}\n", "[All themes](../README.md)\n"]
    for domain, in_domain in grouped(shots, lambda s: s.domain).items():
        front_page.append(f"## {words(domain)}\n")
        for category, in_category in grouped(in_domain, lambda s: s.category).items():
            pages = grouped(in_category, lambda s: s.page)
            front_page += [f"### {words(category)}\n", cells([(words(p.split("/")[-1]) + (f" ({len(of)})" if len(of) > 1 else ""), f"{of[0].state}.webp", f"{p[len(theme) + 1:]}/README.md") for p, of in pages.items()])]
            for page, of in pages.items():
                readme = SCREENS / page / "README.md"
                kept = re.search(r"^Last changed with .*$", readme.read_text(), re.M) if readme.exists() else None
                stamp = kept[0] if kept and page not in changed else f"Last changed with {taken_from()}."
                out = [f"# {words(page.split('/')[-1])}\n", f"[All pages](../../../README.md) · {words(domain)} · {words(category)} · " + " · ".join([THEMES[theme]] + [f"[{THEMES[t]}](../../../../{t}{page[len(theme):]}/README.md)" for t in others]) + "\n", f"{stamp}\n"]
                for group, states in grouped(of, lambda s: s.group).items():
                    out += ([f"## {words(group)}\n"] if group else []) + [cells([(words(s.name), src := s.path[len(page) + 1:] + ".webp", src) for s in states])]
                readme.write_text("\n".join(out).rstrip() + "\n")
    (SCREENS / theme / "README.md").write_text("\n".join(front_page).rstrip() + "\n")


def check(shots):
    """What is missing, in words; nothing where all is well."""
    routes = re.findall(r"^    ([A-Z]\w*)\(", ROUTES.read_text().split("enum class Route(")[1], re.M)
    pictured, paths = {s.route for s in shots}, {s.path for s in shots}
    out = [f"{r}: a page without a picture; give it a line in tools/screens" for r in routes if r not in pictured]
    out += [f"{r}: no such page, but tools/screens names it" for r in sorted(pictured - set(routes))]
    documents = subprocess.run(["git", "-C", str(ROOT), "ls-files", "*.md"], capture_output=True, text=True).stdout.splitlines()
    for document in (d for d in documents if (ROOT / d).exists()):
        out += [f"{document}: shows {p}, which is not in tools/screens" for p in LINK.findall((ROOT / document).read_text()) if p not in paths]
    return out


def main():
    shots = read_lists()
    if sys.argv[1:] == ["--check"]:
        if missing := check(shots):
            sys.exit("\n".join(missing))
        return
    if Image is None:
        sys.exit("Pillow is needed: python3 -m pip install Pillow")
    now = "--now" in sys.argv[1:]
    wanted = [w.strip("/") for w in sys.argv[1:] if w != "--now"]
    under = lambda shot, w: any(p == w or p.startswith(w + "/") for p in (shot.path, shot.state))
    if unknown := [w for w in wanted if not any(under(s, w) for s in shots)]:
        sys.exit(f"Not in tools/screens: {', '.join(unknown)}")
    if not (SCREENS / ".git").exists():
        sys.exit("First: git clone https://github.com/itzmejanak/iCodeScreens.git screens")
    phone = Phone(now)
    changed, done, why = set(), 0, ""
    try:
        for shot in shots:
            if wanted and not any(under(shot, w) for w in wanted):
                continue
            at = shot.path
            new = keep(phone.picture(shot), shot.file)
            if new:
                changed.add(shot.page)
            done += 1
            print(f"{'new ' if new else 'same'} {shot.path}", flush=True)
    except Stopped as stopped:
        why = f"; stopped at {at}: {stopped}"
        phone.close()
    if not why:
        phone.leave()
    galleries(shots, changed)
    print(f"{done} pictures" + why)
    sys.exit(2 if why else 0)


if __name__ == "__main__":
    main()
