#!/usr/bin/env python3
"""Validate Learn lesson JSON files against fm1.core.learn.LearnModel (see docs/LEARN-FORMAT.md).

Usage: tools/validate_lessons.py [lessons_dir]   (default: core/src/main/resources/learn)
Exit code 0 when every file passes.
"""
import json
import os
import sys

KINDS = {"keyboard", "wave", "adsr", "lfo", "beats", "filter", "text"}
TRACKS = {"fundamentals", "synth"}
NEEDS = {"notes", "instrument"}
EV_KINDS = {"note", "cc"}

errors = []


def err(where, msg):
    errors.append("%s: %s" % (where, msg))


def is_num(x):
    return isinstance(x, (int, float)) and not isinstance(x, bool)


def is_int(x):
    return isinstance(x, int) and not isinstance(x, bool)


def need(obj, key, typ, where, check=None):
    if key not in obj:
        err(where, "missing field '%s'" % key)
        return None
    v = obj[key]
    ok = check(v) if check else isinstance(v, typ)
    if not ok:
        err(where, "field '%s' has wrong type/value: %r" % (key, v))
        return None
    return v


def check_lesson(fname, lesson, seen_ids):
    w = fname
    if not isinstance(lesson, dict):
        err(w, "top level is not an object")
        return
    lid = need(lesson, "id", str, w)
    if lid is not None:
        if lid + ".json" != os.path.basename(fname):
            err(w, "id '%s' does not match file name" % lid)
        if lid in seen_ids:
            err(w, "duplicate id '%s'" % lid)
        seen_ids.add(lid)
    need(lesson, "title", str, w, lambda v: isinstance(v, str) and v.strip() != "")
    m = need(lesson, "minutes", int, w, is_int)
    if m is not None and not (1 <= m <= 10):
        err(w, "minutes %d not in 1..10" % m)
    tr = need(lesson, "track", str, w)
    if tr is not None and tr not in TRACKS:
        err(w, "track '%s' not in %s" % (tr, sorted(TRACKS)))
    if lid and tr:
        if (lid[0] == "F") != (tr == "fundamentals") or (lid[0] == "S") != (tr == "synth"):
            err(w, "track '%s' does not fit id '%s'" % (tr, lid))
    need(lesson, "goal", str, w, lambda v: isinstance(v, str) and v.strip() != "")
    if lesson.get("status") != "checked":
        err(w, "status must be 'checked'")
    need(lesson, "tryIt", str, w, lambda v: isinstance(v, str) and v.strip() != "")

    terms = need(lesson, "terms", list, w)
    for i, t in enumerate(terms or []):
        tw = "%s terms[%d]" % (w, i)
        if not isinstance(t, dict):
            err(tw, "not an object")
            continue
        need(t, "term", str, tw, lambda v: isinstance(v, str) and v.strip() != "")
        need(t, "def", str, tw, lambda v: isinstance(v, str) and v.strip() != "")

    secs = need(lesson, "sections", list, w)
    if secs is not None and not secs:
        err(w, "sections is empty")
    for i, s in enumerate(secs or []):
        sw = "%s sections[%d]" % (w, i)
        if not isinstance(s, dict):
            err(sw, "not an object")
            continue
        if "heading" in s and not isinstance(s["heading"], str):
            err(sw, "heading must be a string")
        ps = need(s, "paragraphs", list, sw)
        if ps is not None and not ps:
            err(sw, "no paragraphs")
        for p in ps or []:
            if not isinstance(p, str) or not p.strip():
                err(sw, "empty/non-string paragraph")

    anim = need(lesson, "animation", list, w)
    if anim is not None and not anim:
        err(w, "animation is empty")
    prev_until = 0.0
    for i, s in enumerate(anim or []):
        sw = "%s animation[%d]" % (w, i)
        if not isinstance(s, dict):
            err(sw, "not an object")
            continue
        at = need(s, "at", float, sw, is_num)
        until = need(s, "until", float, sw, is_num)
        if at is not None and until is not None:
            if not at < until:
                err(sw, "at (%s) must be < until (%s)" % (at, until))
            if at < 0:
                err(sw, "negative at")
            if at < prev_until - 1e-9:
                err(sw, "starts before the previous scene ends")
            prev_until = until
        k = need(s, "kind", str, sw)
        if k is not None and k not in KINDS:
            err(sw, "kind '%s' not in %s" % (k, sorted(KINDS)))
        need(s, "caption", str, sw, lambda v: isinstance(v, str) and v.strip() != "")
        need(s, "data", dict, sw)
        d = s.get("data")
        if isinstance(d, dict) and k == "keyboard":
            for key in ("from", "to"):
                if key in d and not (is_int(d[key]) and 0 <= d[key] <= 127):
                    err(sw, "keyboard.%s must be a MIDI number 0..127" % key)
            for key in ("highlight", "bracket"):
                for x in d.get(key, []):
                    if not (is_int(x) and 0 <= x <= 127):
                        err(sw, "keyboard.%s has non-MIDI value %r" % (key, x))
            if d.get("labels", "none") not in ("letters", "midi", "none"):
                err(sw, "keyboard.labels must be letters|midi|none")

    demos = need(lesson, "demos", list, w)
    dids = set()
    for i, d in enumerate(demos or []):
        dw = "%s demos[%d]" % (w, i)
        if not isinstance(d, dict):
            err(dw, "not an object")
            continue
        did = need(d, "id", str, dw)
        if did in dids:
            err(dw, "duplicate demo id '%s'" % did)
        dids.add(did)
        need(d, "label", str, dw, lambda v: isinstance(v, str) and v.strip() != "")
        t = need(d, "tempoBpm", float, dw, is_num)
        if t is not None and not (20 <= t <= 300):
            err(dw, "tempoBpm %s out of range 20..300" % t)
        needs = d.get("needs", "notes")
        if needs not in NEEDS:
            err(dw, "needs '%s' not in %s" % (needs, sorted(NEEDS)))
        evs = need(d, "events", list, dw)
        if evs is not None and not evs:
            err(dw, "no events")
        for j, e in enumerate(evs or []):
            ew = "%s events[%d]" % (dw, j)
            if not isinstance(e, dict):
                err(ew, "not an object")
                continue
            beat = need(e, "beat", float, ew, is_num)
            if beat is not None and beat < 0:
                err(ew, "negative beat")
            kind = e.get("kind", "note")
            if kind not in EV_KINDS:
                err(ew, "kind '%s' not in %s" % (kind, sorted(EV_KINDS)))
            if kind == "cc" and needs != "instrument":
                err(ew, "cc event outside a demo with needs 'instrument'")
            ch = e.get("ch", 1)
            if not (is_int(ch) and 1 <= ch <= 16):
                err(ew, "channel %r not in 1..16" % (ch,))
            a = need(e, "a", int, ew, is_int)
            if a is not None and not (0 <= a <= 127):
                err(ew, "a=%d not in 0..127" % a)
            b = e.get("b", 80)
            if not (is_int(b) and 0 <= b <= 127):
                err(ew, "b=%r not in 0..127" % (b,))
            if kind == "note":
                if b == 0:
                    err(ew, "note velocity 0 would be a Note Off")
                ln = e.get("lenBeats", 1.0)
                if not (is_num(ln) and ln > 0):
                    err(ew, "lenBeats must be > 0")

    chk = lesson.get("check")
    if not isinstance(chk, dict):
        err(w, "missing check")
    else:
        need(chk, "q", str, "%s check" % w, lambda v: isinstance(v, str) and v.strip() != "")
        need(chk, "a", str, "%s check" % w, lambda v: isinstance(v, str) and v.strip() != "")

    srcs = need(lesson, "sources", list, w)
    if srcs is not None and not srcs:
        err(w, "sources is empty")
    for i, s in enumerate(srcs or []):
        sw = "%s sources[%d]" % (w, i)
        if not isinstance(s, dict):
            err(sw, "not an object")
            continue
        need(s, "claim", str, sw, lambda v: isinstance(v, str) and v.strip() != "")
        urls = need(s, "urls", list, sw)
        if urls is not None and not urls:
            err(sw, "no urls")
        for u in urls or []:
            if not (isinstance(u, str) and u.startswith("https://") and " " not in u and len(u) > 12):
                err(sw, "bad url %r" % (u,))


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    d = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "..", "core", "src", "main", "resources", "learn")
    d = os.path.normpath(d)
    if not os.path.isdir(d):
        print("no such directory: " + d)
        return 2
    files = sorted(f for f in os.listdir(d) if f.endswith(".json") and f != "index.json")
    seen = set()
    for f in files:
        try:
            with open(os.path.join(d, f), encoding="utf-8") as fh:
                data = json.load(fh)
        except Exception as ex:
            err(f, "not valid JSON: %s" % ex)
            continue
        check_lesson(f, data, seen)
    ip = os.path.join(d, "index.json")
    if not os.path.exists(ip):
        err("index.json", "missing")
    else:
        try:
            idx = json.load(open(ip, encoding="utf-8"))
            lst = idx.get("lessons")
            if not isinstance(lst, list) or not all(isinstance(x, str) for x in lst):
                err("index.json", "'lessons' must be a list of strings")
            else:
                if len(set(lst)) != len(lst):
                    err("index.json", "duplicate entries")
                present = {f[:-5] for f in files}
                for x in lst:
                    if x not in present:
                        err("index.json", "lists '%s' but %s.json is missing" % (x, x))
                for x in sorted(present - set(lst)):
                    err("index.json", "does not list existing file %s.json" % x)
        except Exception as ex:
            err("index.json", "not valid JSON: %s" % ex)
    if errors:
        print("FAILED: %d problem(s)" % len(errors))
        for e in errors:
            print("  " + e)
        return 1
    print("OK: %d lesson files, index.json lists them all" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main())
