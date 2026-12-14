"""The files that exist once per group of Minecraft versions, and what each copy still lacks (PORTING.md).

    python tools/copies.py                     every copy: its versions, how far it differs, how many commits it is behind
    python tools/copies.py show <name>         the commits that the copies of a class (a part of its path) lack
    python tools/copies.py level <name> [commit]   those copies have everything up to that commit (HEAD) now
    python tools/copies.py lacks [version]     what the oldest version has and the others (or that one) have no file for
    python tools/copies.py check               copies that are the same file twice, or that tools/copies.txt doesn't know

A class's main copy is the one the oldest version compiles; fixes are made there first. tools/copies.txt holds, for every
other copy, the commit up to which the main copy's changes are in it.
"""
import difflib
import pathlib
import re
import subprocess
import sys
from collections import defaultdict

REPO = pathlib.Path(__file__).resolve().parents[1]
LEVELS = REPO / "tools" / "copies.txt"
HEAD_LINES = "# copy | the commit up to which it has its main copy's changes (tools/copies.py level)\n"
VERSIONS = {version: re.findall(r"'(\w+)'", loaders) for version, loaders in
            re.findall(r"^\s+'([\d.]+)': \[loaders: \[([^\]]*)\]", (REPO / "settings.gradle").read_text(encoding="utf-8"), re.M)}
ORDER = list(VERSIONS)


def git(*args):
    return subprocess.run(["git", "-C", str(REPO), *args], capture_output=True, text=True, encoding="utf-8", check=True).stdout


def versions_of(folder, loader):
    """The versions that compile a source folder (settings.gradle describes the names), oldest first."""
    shim = re.sub(r"^(verify|test)_", "", folder)
    if shim in ("main", "verify", "test"):
        named = ORDER
    else:
        index = {version.replace(".", "_"): i for i, version in enumerate(ORDER)}
        named = []
        for part in shim[2:].split("_and_"):
            first, _, last = part.partition("_to_")
            if part.endswith("up"):
                first, last = part[:-2], ORDER[-1].replace(".", "_")
            named += ORDER[index[first]:index[last or first] + 1]
    return [version for version in named if loader is None or loader in VERSIONS[version]]


class Copy:
    def __init__(self, path, root, loader):
        self.path = path.relative_to(REPO).as_posix()
        self.folder, self.name = path.relative_to(root).as_posix().split("/", 1)
        self.kind = re.match(r"verify|test", self.folder)
        self.kind = self.kind.group() if self.kind else "main"
        self.loader = loader
        self.versions = versions_of(self.folder, loader)

    def text(self):
        return (REPO / self.path).read_bytes()

    def where(self):
        return f"{self.loader + ': ' if self.loader else ''}{self.folder}"


def groups():
    """Every file's copies, the main one first."""
    roots = [(REPO / "common" / "src", None)] + [(folder / "src", folder.name) for folder in sorted((REPO / "loader").iterdir())]
    found = defaultdict(list)
    for root, loader in roots:
        for path in sorted(root.rglob("*")):
            if path.is_file():
                copy = Copy(path, root, loader)
                found[copy.kind, copy.name].append(copy)
    out = []
    for copies in found.values():
        shared = any(copy.loader is None for copy in copies)
        # Without a common copy, loaders' files of one name have nothing to do with each other (META-INF/services)
        for loader in [None] if shared else sorted({copy.loader for copy in copies}):
            own = copies if shared else [copy for copy in copies if copy.loader == loader]
            out.append(sorted(own, key=lambda copy: ORDER.index(copy.versions[0])))
    return out


def copied(name=None):
    """The groups with copies, by a part of the path."""
    return [copies for copies in groups() if len(copies) > 1 and (name is None or any(name in copy.path for copy in copies))]


def read_levels():
    lines = LEVELS.read_text(encoding="utf-8").splitlines() if LEVELS.is_file() else []
    return dict(line.split(" | ") for line in lines if line and not line.startswith("#"))


def write_levels(levels):
    known = {copy.path for copies in copied() for copy in copies[1:]}
    LEVELS.write_text(HEAD_LINES + "".join(f"{path} | {levels[path]}\n" for path in sorted(levels) if path in known), encoding="utf-8", newline="\n")


def missing(main, copy, level):
    """
    The commits since a level that changed the main copy, newest first; moves alone don't count. With each, whether it
    changed this copy too: then it is most likely in it already.
    """
    out = []
    in_copy = git("log", "--follow", "--format=%h", f"{level}..HEAD", "--", copy.path).split()
    for entry in git("log", "--follow", "--numstat", "--format=%x00%h %ad %s", "--date=short", f"{level}..HEAD", "--", main.path).split("\0")[1:]:
        title, *rest = entry.strip().splitlines()
        numbers = [line.split("\t")[:2] for line in rest if "\t" in line]
        if any(added != "0" or removed != "0" for added, removed in numbers):
            out.append((title, title.split()[0] in in_copy))
    return out


def short(name):
    return re.sub(r"^(java|resources)/(com/rinkynooble/shaderscompanion/)?", "", name)


def show_all():
    levels = read_levels()
    total = 0
    for copies in sorted(copied(), key=lambda c: (c[0].kind, c[0].name)):
        main = copies[0]
        lines = main.text().decode("utf-8").splitlines()
        print(f"{'' if main.kind == 'main' else main.kind + ' '}{short(main.name)}: {main.where()}, {len(lines)} lines")
        for copy in copies[1:]:
            total += 1
            other = copy.text().decode("utf-8").splitlines()
            differing = sum(line[:1] in "+-" for line in difflib.unified_diff(lines, other, lineterm="", n=0)) - 2
            level = levels.get(copy.path)
            behind = "level unknown" if level is None else f"{sum(not both for _, both in missing(main, copy, level))} commits behind"
            print(f"    {copy.where():32} {len(other):5} lines, {max(0, differing):4} lines differ, {behind}")
    print(f"{len(copied())} files with {total} copies besides the main one")


def show(name):
    levels = read_levels()
    for copies in copied(name):
        main = copies[0]
        print(f"{main.path}")
        for copy in copies[1:]:
            level = levels.get(copy.path)
            print(f"  {copy.path}")
            if level is None:
                print("    level unknown: compare the two files, then python tools/copies.py level")
                continue
            for commit, both in missing(main, copy, level):
                print("    " + commit + (" (changed this copy too)" if both else ""))
            print(f"    (git log -p --follow {level}..HEAD -- {main.path})")


def set_level(name, commit="HEAD"):
    commit = git("rev-parse", "--short=9", commit).strip()
    levels = read_levels()
    for copies in copied(name):
        for copy in copies[1:]:
            if name in copy.path or name in copies[0].path:
                levels[copy.path] = commit
                print(f"{copy.path} | {commit}")
    write_levels(levels)


def lacks(only=None):
    for version in [only] if only else ORDER[1:]:
        print(f"{version}:")
        for copies in groups():
            have = {v for copy in copies for v in copy.versions}
            if copies[0].kind == "main" and ORDER[0] in have and version not in have and not re.search("/forge/|META-INF", copies[0].name):
                print(f"    {short(copies[0].name)}")


def check():
    levels = read_levels()
    problems = []
    for copies in copied():
        seen = {}
        for copy in copies:
            same = seen.setdefault(copy.text(), copy)
            if same is not copy and same.loader == copy.loader:
                problems.append(f"{same.path} and {copy.path} are the same: one folder for both (settings.gradle)")
        problems += [f"{copy.path}: not in tools/copies.txt (python tools/copies.py level)" for copy in copies[1:] if copy.path not in levels]
    known = {copy.path for copies in copied() for copy in copies[1:]}
    problems += [f"{path} is in tools/copies.txt, but is no copy any more" for path in levels if path not in known]
    print("\n".join(problems) or f"{len(known)} copies, all known")
    return 1 if problems else 0


if __name__ == "__main__":
    command, *arguments = sys.argv[1:] or ["all"]
    commands = {"all": show_all, "show": show, "level": set_level, "lacks": lacks, "check": check}
    if command not in commands or command in ("show", "level") and not arguments:
        sys.exit(__doc__)
    sys.exit(commands[command](*arguments))
