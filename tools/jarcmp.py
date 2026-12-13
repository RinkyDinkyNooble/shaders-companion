"""Shows what a change did to a mod jar, or that it did nothing. Compares two jars: entry names (and order), then every entry's bytes; classes that differ are compared again by
`javap -c -p` (constant pool indexes left out), other entries are listed.

    python tools/jarcmp.py old.jar new.jar [--javap <javap>] [--ignore <entry>...]

Prints one summary line, then each difference. Exit code 0 when every class is byte-identical or javap-equal and no
entry but the ignored ones differs.
"""
import os
import re
import subprocess
import sys
import tempfile
import zipfile

# The newest JDK of the build's reads every version's classes
JAVAP = next((os.path.join(os.environ[jdk], 'bin', 'javap') for jdk in ('JDK25', 'JDK21', 'JAVA_HOME') if os.environ.get(jdk)), 'javap')


def javap(javap_exe, data):
    with tempfile.TemporaryDirectory() as tmp:
        path = os.path.join(tmp, 'C.class')
        with open(path, 'wb') as fh:
            fh.write(data)
        out = subprocess.run([javap_exe, '-c', '-p', path], capture_output=True, text=True, check=True).stdout
    lines = []
    for line in out.splitlines():
        if line.startswith('Classfile') or line.startswith('  Last modified') or line.startswith('  SHA-256') or line.startswith('  MD5'):
            continue
        # constant pool indexes (#12) differ when only the pool's order does
        lines.append(re.sub(r'#\d+(:#\d+)?', '#', line))
    return lines


def main():
    args = sys.argv[1:]
    javap_exe = JAVAP
    ignore = set()
    if '--javap' in args:
        i = args.index('--javap')
        javap_exe = args[i + 1]
        del args[i:i + 2]
    if '--ignore' in args:
        i = args.index('--ignore')
        ignore = set(args[i + 1:])
        del args[i:]
    old, new = args
    a, b = zipfile.ZipFile(old), zipfile.ZipFile(new)
    names_a = [i.filename for i in a.infolist() if not i.is_dir()]
    names_b = [i.filename for i in b.infolist() if not i.is_dir()]
    only_a = sorted(set(names_a) - set(names_b))
    only_b = sorted(set(names_b) - set(names_a))
    common = [n for n in names_a if n in set(names_b)]
    same_order = [n for n in names_a if n in common] == [n for n in names_b if n in common]
    classes = [n for n in common if n.endswith('.class')]
    identical = javap_equal = 0
    class_diffs, other_diffs = [], []
    for n in common:
        da, db = a.read(n), b.read(n)
        if n.endswith('.class'):
            if da == db:
                identical += 1
            elif javap(javap_exe, da) == javap(javap_exe, db):
                javap_equal += 1
            else:
                class_diffs.append(n)
        elif da != db and n not in ignore:
            other_diffs.append(n)
    ok = not only_a and not only_b and not class_diffs and not other_diffs
    print(f'{os.path.basename(old)} vs {os.path.basename(new)}: entries {len(names_a)}/{len(names_b)}'
          f'{", same order" if same_order else ", order differs"}; classes {len(classes)}: {identical} byte-identical,'
          f' {javap_equal} javap-equal, {len(class_diffs)} differ; other entries differing: {len(other_diffs)}'
          f'{" (ignored: " + ", ".join(sorted(i for i in ignore if i in common and a.read(i) != b.read(i))) + ")" if ignore else ""}')
    for n in only_a:
        print('  only in old: ' + n)
    for n in only_b:
        print('  only in new: ' + n)
    for n in class_diffs:
        print('  class differs: ' + n)
    for n in other_diffs:
        print('  entry differs: ' + n)
    sys.exit(0 if ok else 1)


if __name__ == '__main__':
    main()
