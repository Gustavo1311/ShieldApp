#!/usr/bin/env python3
"""Checks that every interface text (T.t) has a translation in the en.tsv of the package shield-base (the APK carries a
copy of it). Exits with an error if one is missing."""
import glob, os, re, sys
R = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
keys = {}
for f in sorted(glob.glob(f"{R}/app/src/main/java/**/*.java", recursive=True) + glob.glob(f"{R}/os/packages/*/src/*.java")):
    s = open(f).read()
    for k in re.findall(r'T\.t\("((?:[^"\\]|\\.)*)"', s): keys.setdefault(k, os.path.basename(f))
    if f.endswith("/Theme.java"):
        for arr in re.findall(r'_NAMES = \{([^}]*)\}', s):
            for k in re.findall(r'"([^"]*)"', arr): keys.setdefault(k, "Theme.java")
    for arr in re.findall(r'/\* translate \*/ \{(.*?)\};', s):
        for k in re.findall(r'"([A-ZÀ-Ú][^"]*)"', arr): keys.setdefault(k, os.path.basename(f))
p = f"{R}/os/packages/shield-base/root/usr/share/shield/i18n/en.tsv"
have = dict(l.rstrip("\n").split("\t", 1) for l in open(p) if "\t" in l) if os.path.exists(p) else {}
miss = [k for k in keys if k not in have]
bad = [k for k in have if k.count("%s") != have[k].count("%s")]
for k in miss: print(k)
for k in bad: print("DIFFERENT FORMAT", k)
sys.exit(1 if miss or bad else 0)
