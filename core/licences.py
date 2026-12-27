#!/usr/bin/env python3
"""Writes the licences of all that is built into the core to the file that goes into the mod's jar.

licences.py [--check]    run in core/; with --check it only tells whether the file is up to date.
"""
import json
import pathlib
import subprocess
import sys

TARGETS = ["x86_64-pc-windows-msvc", "x86_64-unknown-linux-gnu", "aarch64-unknown-linux-gnu",
           "x86_64-apple-darwin", "aarch64-apple-darwin"]
OUT = pathlib.Path(__file__).resolve().parent.parent / "mod/src/main/resources/licenses/world-engine-core.txt"
MIT = """Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit
persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the
Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR
OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE."""


def macro(package):
    return any("proc-macro" in target["kind"] for target in package["targets"])


def linked(target):
    """The packages of others that end up in the core for this target."""
    meta = json.loads(subprocess.run(["cargo", "metadata", "--format-version", "1", "--locked", "--filter-platform",
                                      target], check=True, capture_output=True).stdout)
    packages = {p["id"]: p for p in meta["packages"]}
    nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
    todo = [i for i in meta["workspace_members"] if packages[i]["name"] == "we-ffi"]
    seen = set()
    while todo:
        i = todo.pop()
        if i in seen or macro(packages[i]):
            continue
        seen.add(i)
        todo += [d["pkg"] for d in nodes[i]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
    return {i: packages[i] for i in seen if i not in meta["workspace_members"]}


def text(package):
    """The licence it is used under, MIT where there is a choice, with its notices; None for Apache's own text."""
    files = {f.name.upper(): f for f in pathlib.Path(package["manifest_path"]).parent.iterdir() if f.is_file()}
    notices = [f.read_text("utf-8").strip() for name, f in sorted(files.items()) if name.startswith("NOTICE")]
    choice = package["license"].replace("/", " OR ")
    own = [f for name, f in sorted(files.items()) if name.startswith(("LICENSE", "LICENCE"))
           and (" OR " not in choice or "MIT" in name)]
    if own:
        body = own[0].read_text("utf-8").strip()
        body = None if "Apache License" in body and "Version 2.0" in body else body
    elif "MIT" in choice:
        body = f"Copyright (c) {', '.join(package['authors']) or 'its authors'}\n\n{MIT}"
    else:
        assert choice == "Apache-2.0", (package["name"], choice)
        body = None
    return "\n\n".join(notices + ([body] if body else [])), body is None


def main():
    packages = {}
    for target in TARGETS:
        packages.update(linked(target))
    texts = {}
    apache = None
    for package in sorted(packages.values(), key=lambda p: (p["name"], p["version"])):
        body, is_apache = text(package)
        body = "\n".join(line.rstrip() for line in body.splitlines())
        texts.setdefault((body, is_apache), []).append(f"{package['name']} {package['version']}")
        for file in sorted(pathlib.Path(package["manifest_path"]).parent.glob("LICENSE*")):
            if apache is None and "TERMS AND CONDITIONS" in (whole := file.read_text("utf-8")):
                apache = "\n".join(line.rstrip() for line in whole.strip("\n").splitlines())
    out = ["World Engine's core, the native library in this jar, contains the libraries below, each under the licence",
           "that follows its name, and the standard library of Rust."]
    out += rule(["The Rust standard library"], f"Copyright (c) The Rust Project Contributors\n\n{MIT}")
    for (body, is_apache), names in texts.items():
        if body:
            out += rule(names, body + ("\n\nUnder the Apache License 2.0, below." if is_apache else ""))
    plain = [name for (body, is_apache), names in texts.items() if is_apache and not body for name in names]
    out += rule(plain + ["", "Under the Apache License 2.0:"], apache)
    whole = "\n".join(out) + "\n"
    if "--check" in sys.argv:
        if not OUT.exists() or OUT.read_text("utf-8") != whole:
            sys.exit(f"{OUT} is out of date: run core/licences.py")
    else:
        OUT.parent.mkdir(parents=True, exist_ok=True)
        OUT.write_text(whole, "utf-8")
        print(f"{len(packages)} libraries, {len(texts)} different texts")


def rule(names, body):
    return ["", "=" * 100, *names, "=" * 100, "", body]


main()
