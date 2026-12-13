"""Copies a Forge 1.20.1 mod's jar for a dev run, whose game has official names: the nested jars left out (they keep
production names and would be loaded too) and the SRG names in its access transformer and in its classes' strings (mixins
without a refmap name their targets there) turned into the official ones; ModDevGradle only remaps the classes' own
references. A mixin's target given as a method's SRG name alone gets its descriptor too: official names are overloaded.
The mixins no longer have to find every target (defaultRequire 0): a target that is a lambda has another name in the dev
client and stays unchanged; the mixin log says which.

    python tools/devmod.py <jar> <target jar>

The names come from a build of 1.20.1 (gradlew :mc1_20_1:forge:compileJava).
"""
import pathlib
import re
import struct
import sys
import zipfile

MAPPINGS = pathlib.Path(__file__).resolve().parents[1] / "versions/1.20.1/forge/build/moddev/artifacts/intermediateToNamed.srg"
names, signatures = {}, {}


def read_names():
    if not MAPPINGS.is_file():
        sys.exit(f"no {MAPPINGS}: build 1.20.1 first (gradlew :mc1_20_1:forge:compileJava)")
    for line in MAPPINGS.read_text().splitlines():
        part = line.split()
        if part[0] == "FD:":
            names[part[1].rsplit("/", 1)[1]] = part[2].rsplit("/", 1)[1]
        elif part[0] == "MD:":
            srg = part[1].rsplit("/", 1)[1]
            names[srg] = part[3].rsplit("/", 1)[1]
            if re.fullmatch(r"m_\d+_", srg):
                signatures[srg] = names[srg] + part[4]


SRG = re.compile(rb"\b[fm]_\d+_")


def official(match):
    return names.get(match.group().decode(), match.group().decode()).encode()


def u2(data, at):
    return struct.unpack(">H", data[at:at + 2])[0]


def rename(data):
    """A class file with the SRG names in its constant pool's texts (names and strings alike) made official."""
    pool, at, entry = {}, 10, 1
    count = u2(data, 8)
    while entry < count:
        tag = data[at]
        size = 3 + u2(data, at + 1) if tag == 1 else \
            {3: 5, 4: 5, 5: 9, 6: 9, 7: 3, 8: 3, 9: 5, 10: 5, 11: 5, 12: 5, 15: 4, 16: 3, 17: 5, 18: 5, 19: 3, 20: 3}[tag]
        pool[entry] = data[at:at + size]
        at += size
        entry += 2 if tag in (5, 6) else 1
    rest = bytearray(data[at:])
    texts = {index: e[3:].decode("utf-8", "replace") for index, e in pool.items() if e[0] == 1}
    added = []

    def value(i, name):
        """Past the annotation value at i; a "method" that is an SRG name alone is pointed at a new text with its descriptor."""
        tag = chr(rest[i])
        if tag == "e":
            return i + 5
        if tag == "@":
            return annotation(i + 1)
        if tag == "[":
            n, i = u2(rest, i + 1), i + 3
            for _ in range(n):
                i = value(i, name)
            return i
        if tag == "s" and name == "method" and texts[u2(rest, i + 1)] in signatures:
            text = signatures[texts[u2(rest, i + 1)]].encode()
            rest[i + 1:i + 3] = struct.pack(">H", count + len(added))
            added.append(b"\x01" + struct.pack(">H", len(text)) + text)
        return i + 3

    def annotation(i):
        pairs, i = u2(rest, i + 2), i + 4
        for _ in range(pairs):
            i = value(i + 2, texts[u2(rest, i)])
        return i

    i = 8 + 2 * u2(rest, 6)
    for _ in range(2):
        n, i = u2(rest, i), i + 2
        for _ in range(n):
            attributes, i = u2(rest, i + 6), i + 8
            for _ in range(attributes):
                if texts[u2(rest, i)] in ("RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations"):
                    a = i + 8
                    for _ in range(u2(rest, i + 6)):
                        a = annotation(a)
                i += 6 + struct.unpack(">I", rest[i + 2:i + 6])[0]
    out = bytearray(data[:8]) + struct.pack(">H", count + len(added))
    for e in pool.values():
        if e[0] == 1:
            text = SRG.sub(official, e[3:])
            e = b"\x01" + struct.pack(">H", len(text)) + text
        out += e
    return bytes(out + b"".join(added) + rest)


def prepare(jar, target):
    if not names:
        read_names()
    source = zipfile.ZipFile(jar)
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as out:
        for info in source.infolist():
            data = source.read(info)
            if info.filename.startswith("META-INF/jarjar/"):
                continue
            if info.filename == "META-INF/accesstransformer.cfg":
                text, changed = re.subn(r"\b[fm]_\d+_", lambda m: names.get(m.group(), m.group()), data.decode())
                data = text.encode()
                print("access transformer:", changed, "names, left over:", re.findall(r"\b[fm]_\d+_", text))
            if re.fullmatch(r"[^/]*mixins?\.json", info.filename) or re.fullmatch(r"[^/]*mixins\.[^/]*json", info.filename):
                data = re.sub(rb'("defaultRequire"\s*:\s*)1', rb"\g<1>0", data)
            if info.filename.endswith(".class"):
                data = rename(data)
            out.writestr(info.filename, data)


if __name__ == "__main__":
    prepare(sys.argv[1], sys.argv[2])
