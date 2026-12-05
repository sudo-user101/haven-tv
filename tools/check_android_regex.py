#!/usr/bin/env python3
"""Fails when a Java regex literal would compile on the desktop JDK but crash on Android.

Android uses ICU regex, which rejects a bare '}' (and a bare '{' that isn't a {n,m} count) that
desktop Java treats as a literal. This crashed Apex on the TV on 2026-11-20 while every JDK test passed.
Checks string literals passed to Pattern.compile / matches / replaceAll / replaceFirst / split.
"""
import glob, os, re, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
CALLS = re.compile(r'(?:Pattern\.compile|\.matches|\.replaceAll|\.replaceFirst|\.split)\(\s*((?:"(?:[^"\\]|\\.)*"\s*\+?\s*)+)')
LITERAL = re.compile(r'"((?:[^"\\]|\\.)*)"')

def unsafe(rx):
    i, depth = 0, 0
    while i < len(rx):
        c = rx[i]
        if c == '\\':
            if rx[i + 1:i + 2] in ('p', 'P') and rx[i + 2:i + 3] == '{':
                close = rx.find('}', i + 3)
                i = close + 1 if close > 0 else i + 2
            else:
                i += 2
            continue
        if c == '[':
            j = i + 1
            if rx[j:j + 1] == '^': j += 1
            if rx[j:j + 1] == ']': j += 1
            while j < len(rx) and rx[j] != ']':
                j += 2 if rx[j] == '\\' else 1
            i = j + 1
            continue
        if c == '{':
            if re.match(r'\{\d+(,\d*)?\}', rx[i:]): depth += 1
            else: return "bare '{'"
        elif c == '}':
            if depth: depth -= 1
            else: return "bare '}'"
        i += 1
    return None

problems = []
for path in glob.glob(os.path.join(ROOT, '*', 'src', '**', '*.java'), recursive=True):
    source = open(path, encoding='utf-8').read()
    for match in CALLS.finditer(source):
        java = ''.join(LITERAL.findall(match.group(1)))
        try: regex = java.encode('latin-1', 'backslashreplace').decode('unicode_escape')
        except Exception: regex = java.replace('\\\\', '\\')
        why = unsafe(regex)
        if why:
            problems.append("%s:%d %s in %s" % (os.path.relpath(path, ROOT), source[:match.start()].count('\n') + 1, why, java[:80]))
for p in problems: print(p)
print("android regex check: %s" % ("ALL PASSED" if not problems else "%d problem(s)" % len(problems)))
sys.exit(1 if problems else 0)
