"""The mods a dev run on Forge 1.20.1 can load from libs/ (the flags are in versions/1.20.1/forge/build.gradle). A build needs
none of them.

    python tools/libs.py                  which of them are in libs/, and where the others come from
    python tools/libs.py --fetch [name...]   gets the missing ones (or only those named) that have a public address

What is done with a file once its hash is checked:
  as it is   copied
  stripped   copied without its nested jars, which keep production names and would be loaded too
  official   the same, with the names in its mixins turned into the dev client's (devmod.py)
  nested     taken out of another mod's jar, where it lies in META-INF/jarjar
  java 17    made from another file in libs/ without its classes for newer Java, which the dev run's renaming can't read
"""
import hashlib
import io
import pathlib
import sys
import tempfile
import urllib.request
import zipfile

import devmod

LIBS = pathlib.Path(__file__).resolve().parents[1] / "libs"
CDN = "https://cdn.modrinth.com/data/"
SBW = "Cd3DYqzn/versions/81Iyv9ao/superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar"
SBW_HASH = ("985e0a3f02deddfaec95db72a3761994030fc2b72ccd53e90c0265c59d9467e0"
            "9fabac111b1ab1d777b4a66c03e1fa3f9f58c963c471ef40462cf25573bbe4ad")
TACZ = "SzzJttH8/versions/AzCBJlex/tacz-1.20.1-1.1.8-hotfix2.jar"
TACZ_HASH = ("fa8b4bd4a7a0835092bccbb28a18461642d4e7a2f6fdb762ac4978d4dbc31d1f"
             "0f61c685343a61607dce3d1cd89f4314b61a9f8811960b9d0604692ac3fff96d")
TACZ12 = "SzzJttH8/versions/4yAbMXbz/tacz-forge-1.20.1-1.2.0-hotfix.jar"
TACZ12_HASH = ("293708e01cc997834f6ab1ae62b1e67c11aecbd834d5fd81f08a647dc550f5db"
               "e460ce5c1a85b68781d733d16ce3422996514fcf3acd722e7cf73e9cabb81937")

# name in libs/: (the dev run's flag, what is done, the file on Modrinth's CDN, its hash (SHA-256 or SHA-512),
# for a nested jar its own SHA-256)
FETCHED = {
    "chunky-1.3.146.jar": ("devChunky", "as it is", "fALzjamp/versions/4FTDk9wv/Chunky-1.3.146.jar",
                           "996a3c9b53e6c0e0850fb9e78d3546d2c37a1b789ddaf529b17e4fe62ab23141"),
    "betterblockz-0.2.10.jar": ("devBlockz", "as it is", "oPU4euBQ/versions/jU3M3Rc4/betterblockz-0.2.10-1.20.1-forge.jar",
                                "d99086e9984eb1b7fa691888d070cc3fde3170bb2403cc4cfaa55661bbfa7ace"),
    "tfth-1.1b.jar": ("devTfth", "as it is", "sGz64mG6/versions/8g9cu75G/TFTH%201.1b.jar",
                      "168e5e5d619ee4f45c386e93e36142f8ca1ad76912adaf02fcef2d6051846228"),
    "mekanism-10.4.16.80.jar": ("devMek", "as it is", "Ce6I4WUE/versions/uxe1WQp4/Mekanism-1.20.1-10.4.16.80.jar",
                                "3b0d191fa4a45e662f9725991d76a30192f30186abb2ba694b873b5f7b9358d2"),
    "mekanismgenerators-10.4.16.80.jar": ("devMek", "as it is", "OFVYKsAk/versions/Th4Czz4N/MekanismGenerators-1.20.1-10.4.16.80.jar",
                                          "be2d5b8553f8638cfabf491002f95cef6acef210f627addb391f5af713502512"),
    "farmersdelight-1.3.4.jar": ("devPlants", "stripped", "R2OftAxM/versions/SiIpcZzM/FarmersDelight-1.20.1-1.3.4.jar",
                                 "932ae0ab95fa0755bb5a79fbf1d1e31d0e86f3c0f5186796ed06973a3019a618"
                                 "ee8c66a4eae5b901909aed6232abb2bd3b1ff0e1905f74fc70644fada94a80b5"),
    "flerovium-1.2.19.jar": ("devEyes", "official", "4Rh1Mobu/versions/nBTmGp0v/flerovium-forge-1.20.1-1.2.19-all.jar",
                             "a137aed55fc3a845df7a7b8dfa3c59107bcb1aa0490f2d5f442b2b21a40fdf0f"
                             "dddd43da2a3d80417e7eb8dc701e6e1cded341889a69dc5ca45356c7417101b7"),
    "entitytexturefeatures-7.2.7.jar": ("devEyes", "official", "BVzZfTc1/versions/LKunXpGS/entity_texture_features-7.2.7-1.20.1-forge.jar",
                                        "db929c8ec04b1a2d0aa7156d70483c252a77dadeef565e5fb51ab00b0975e2e7"
                                        "1a1ea924506222648b06d8d44a2f3b9cdc4c62ef8b183c20302a70ad871fa006"),
    "entitymodelfeatures-3.3.12.jar": ("devEyes", "official", "4I1XuqiY/versions/mQR6L8Qe/entity_model_features-3.3.12-1.20.1-forge.jar",
                                       "caef975883a15f7ec34010bce5bc81d4eea16f31204c04eb378ac5488a8d5874"
                                       "b0ffc2c396656e20d3bd287eb2061a956c85a7e58e98a78f727c86e5f4f334ab"),
    "superbwarfare-0.8.9.2.jar": ("devSbw", "stripped", SBW, SBW_HASH),
    "simplebedrockmodel-2.5.1.jar": ("devSbw devTacz", "nested", SBW, SBW_HASH, "323612d16de1d68a1dadc02b3329bfc0614d015ef70995bce7098adf38a437dc"),
    "ponder-1.0.91.jar": ("devSbw", "nested", SBW, SBW_HASH, "86e6b64372aba6d9c56f2c35725ea26d8febf2c75eed9950566e7f2849443b34"),
    "flywheel-1.0.5.jar": ("devSbw", "nested", SBW, SBW_HASH, "316ca250f19244956b5f0cd75329309ea65a77b4b8da854389b6a9222e7f427c"),
    "rhino-1.8.1-SNAPSHOT.jar": ("devSbw", "nested", SBW, SBW_HASH, "4aab6124356e91e16263fa065556444b96bf5d9438e1399914cd971ef8b73616"),
    "curios-5.14.1.jar": ("devSbw", "as it is", "vvuO3ImH/versions/IPQlZkz1/curios-forge-5.14.1%2B1.20.1.jar",
                          "1e817919a35b37cf30524aaec73f0ca5130452f23f168f844854df282eb8e51f"),
    "clothconfig-11.1.136.jar": ("devSbw", "as it is", "9s6osm5g/versions/t8TXrZvZ/cloth-config-11.1.136-forge.jar",
                                 "1e895e85cf5b1e1905ef3178ec155c8badfe22a1577b92c09143a5aa1f4ce0f2"),
    "tacz-1.1.8.jar": ("devTacz", "stripped", TACZ, TACZ_HASH),
    "luaj-core-3.0.8.jar": ("devTacz", "nested", TACZ, TACZ_HASH, "6050678ca1dad5e2a4c401cc9ce968d282d30105b2ea46f79c30abccdfa30fbe"),
    "luaj-jse-3.0.8.jar": ("devTacz", "nested", TACZ, TACZ_HASH, "1783d249b5152c6f110c1bcca5fb0d4ef0075fc291c912f6b74e2bb61472e95e"),
    "commons-math3-3.6.1.jar": ("devTacz", "nested", TACZ, TACZ_HASH, "1e56d7b058d28b65abd256b8458e3885b674c1d588fa43cd7d1cbb9c7ef2b308"),
    "bcel-6.6.1.jar": ("devTacz", "nested", TACZ, TACZ_HASH, "50e909f555c772285d0f282d22ec7ca246010fa6996d40226357a28555445904"),
    "tacz-forge-1.2.0-hotfix.jar": ("devTacz=1.2", "stripped", TACZ12, TACZ12_HASH),
    "simplebedrockmodel-2.6.3.jar": ("devTacz=1.2", "nested", TACZ12, TACZ12_HASH, "e225bce67aa71ae191880458a1d22d5484768c53265ba1b805f0adfa0d67959d"),
    "taczaccel-1.3.2.jar": ("devTaczAccel", "as it is", "ItBozuE9/versions/VhF07F8Y/taczaccel-omni-1.3.2.jar",
                            "fe4045d5283724f0d8ebcf4bc145e086cffd5e0d927fc68195422623cfee94af"),
}
# Without a public address for exactly this file: name in libs/: (flag, where it is to be found, SHA-256)
BY_HAND = {
    "geckolib-4.8.4.jar": ("devSbw devTfth", "CurseForge, GeckoLib 4.8.4 for Forge 1.20.1", "c04abba4fd354dd8c0e8a732f1f05f4dca893d2e1d962b2ab128bbd411478747"),
    "lathe-0.3.0.jar": ("devBlockz", "CurseForge, Lathe 0.3.0 for Forge 1.20.1", "2f58539debfc0234cbce1618aee7e7977ea3a574bbb2854f9b29ee82e8289435"),
    "modern-furniture-fixed-1.0.2.jar": ("devFurniture", "CurseForge, Modern Furniture Forked 1.0.2", "15f051f23f28a6d3eb781db8a6acec9d7506d1883a6986cf8b8fa1bce6e97ede"),
    "quantified-2.2.4.jar": ("devTaczAccel", "CurseForge, Quantified API 2.2.4", "f3c71df7388f25e836ab99703fd641d5521e9f2092934e2033e0a005993363ae"),
    "superbwarfareperformancefix-1.1.1.jar": ("devSbwFix=1.1.1", "CurseForge, Superb Warfare Performance Fix 1.1.1",
                                              "e31bc6b46c51eb914b9923831f6d78ddf9a7c1c849bb782c1c42f9fddf0721c4"),
}
# Made here from a file in libs/, "java 17": name: that file's
MADE = {"quantified-2.2.4-java17.jar": "quantified-2.2.4.jar"}


def matches(data, expected):
    return (hashlib.sha256 if len(expected) == 64 else hashlib.sha512)(data).hexdigest() == expected


def expected_hash(name):
    """The hash of the file in libs/; None for one that is changed on the way there (its source is checked instead)."""
    if name in BY_HAND:
        return BY_HAND[name][2]
    entry = FETCHED[name]
    return {"as it is": entry[3], "nested": entry[-1]}.get(entry[1])


def state(name):
    jar = LIBS / name
    if not jar.is_file():
        return "missing"
    if name in MADE:
        return "there"
    expected = expected_hash(name)
    if expected is None:
        return "there"
    return "there" if matches(jar.read_bytes(), expected) else "ANOTHER FILE"


def show():
    for name in sorted([*FETCHED, *BY_HAND]):
        flag = (FETCHED.get(name) or BY_HAND[name])[0]
        source = CDN + FETCHED[name][2] + f" ({FETCHED[name][1]})" if name in FETCHED else BY_HAND[name][1]
        print(f"{state(name):13} {name:40} -P{flag.replace(' ', ', -P'):26} {source}")
    for name, origin in MADE.items():
        print(f"{state(name):13} {name:40} -P{BY_HAND[origin][0]:26} made from {origin} (java 17)")


def without_nested(data):
    out = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as source, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as target:
        for info in source.infolist():
            if not info.filename.startswith("META-INF/jarjar/"):
                target.writestr(info.filename, source.read(info))
    return out.getvalue()


def java17_only(data):
    out = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as source, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as target:
        for info in source.infolist():
            content = source.read(info)
            if not info.filename.endswith(".class") or int.from_bytes(content[6:8], "big") <= 61:
                target.writestr(info.filename, content)
    return out.getvalue()


def make():
    for name, origin in MADE.items():
        if state(name) == "missing" and state(origin) == "there":
            (LIBS / name).write_bytes(java17_only((LIBS / origin).read_bytes()))
            print(f"{name}: made from {origin}")


def nested(data, expected):
    with zipfile.ZipFile(io.BytesIO(data)) as source:
        for info in source.infolist():
            if info.filename.startswith("META-INF/jarjar/") and info.filename.endswith(".jar") and matches(source.read(info), expected):
                return source.read(info)
    sys.exit("no nested jar with the hash " + expected)


def fetch(wanted):
    LIBS.mkdir(exist_ok=True)
    downloads = {}
    for name in wanted:
        if name not in FETCHED:
            print(f"{name}: {BY_HAND[name][1] if name in BY_HAND else 'not a jar libs/ needs'}")
            continue
        _, how, address, source_hash, *own_hash = FETCHED[name]
        if address not in downloads:
            print("getting " + CDN + address)
            request = urllib.request.Request(CDN + address, headers={"User-Agent": "libs.py"})
            with urllib.request.urlopen(request, timeout=120) as answer:
                downloads[address] = answer.read()
            if not matches(downloads[address], source_hash):
                sys.exit(f"{CDN + address} isn't the file it was (its hash differs): nothing written")
        data = downloads[address]
        if how == "official":
            with tempfile.TemporaryDirectory() as folder:
                source = pathlib.Path(folder) / "mod.jar"
                source.write_bytes(data)
                devmod.prepare(source, LIBS / name)
        else:
            (LIBS / name).write_bytes(nested(data, own_hash[0]) if how == "nested" else without_nested(data) if how == "stripped" else data)
        print(f"{name}: {state(name)}")


if __name__ == "__main__":
    if "--fetch" in sys.argv:
        fetch([a for a in sys.argv[1:] if a != "--fetch"] or [name for name in FETCHED if state(name) == "missing"])
        make()
    else:
        show()
