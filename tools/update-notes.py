#!/usr/bin/env python3
"""编译后刷新 update-notes.json(保留 notes 说明)。
Coda 段写 version+build, App 按版本/构建号判断更新,不再靠 updatedAt
(每次刷新都变会同版本误报, 2026-12-27 Kan 截图)。
构建号只在版本变化或首次时写入: workflow 每次重编构建号都是新时间戳,
若每次都写, 同版本也会被判新版。以后 Coda 真更新时改 update-notes.json
的 coda.version 并删掉 coda.build, 下次编译自动写入新构建号。
提交用 [skip ci] 防死循环。"""
import datetime, json, os, pathlib, re
p = pathlib.Path(__file__).resolve().parent.parent / "update-notes.json"
data = json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
base = "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/"
sec = data.setdefault("zhuigeman", {})
sec["updatedAt"] = now
sec["downloads"] = {"ios": base + "zhuigeman-iOS.ipa", "mac": base + "zhuigeman-Mac.dmg"}
sec.setdefault("date", now[:10]); sec.setdefault("notes", "")
pbx = (p.parent / "kanime/AnimeRepublic.xcodeproj/project.pbxproj").read_text(encoding="utf-8")
m = re.search(r"MARKETING_VERSION = ([0-9.]+);", pbx)
if m:
    sec["version"] = m.group(1)
coda = data.setdefault("coda", {})
_vf = p.parent / "coda" / "VERSION"
version = _vf.read_text(encoding="utf-8").strip() if _vf.exists() else (coda.get("version") or "1.2.1")
build = os.environ.get("CODA_BUILD_NUMBER", "")
if build and (not coda.get("build") or coda.get("version") != version):
    coda["build"] = build
    coda["updatedAt"] = now
coda["version"] = version
coda["downloads"] = {"ios": base + "Coda-iOS.ipa", "mac": base + f"Coda-Mac-{version}-toolbox.zip"}
coda.setdefault("date", now[:10]); coda.setdefault("notes", "")
p.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print("update-notes.json coda", version, coda.get("build"))
