#!/usr/bin/env python3
"""编译后刷新 update-notes.json(保留 notes 说明)。
Coda 段写 version+build(构建号由 workflow 按 coda 相关文件最后提交时间
确定性生成, 无关重编构建号不变), App 按版本/构建号判断更新,
不再靠 updatedAt(每次刷新都变会同版本误报)。[skip ci] 防死循环。"""
import datetime, json, os, pathlib, re
p = pathlib.Path(__file__).resolve().parent.parent / "update-notes.json"
data = json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
base = "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/"
# 追个漫照旧刷新
sec = data.setdefault("zhuigeman", {})
sec["updatedAt"] = now
sec["downloads"] = {"ios": base + "zhuigeman-iOS.ipa", "mac": base + "zhuigeman-Mac.dmg"}
sec.setdefault("date", now[:10]); sec.setdefault("notes", "")
pbx = (p.parent / "kanime/AnimeRepublic.xcodeproj/project.pbxproj").read_text(encoding="utf-8")
m = re.search(r"MARKETING_VERSION = ([0-9.]+);", pbx)
if m:
    sec["version"] = m.group(1)
# Coda: 只有版本/构建号真变了才刷新 updatedAt
coda = data.setdefault("coda", {})
version = os.environ.get("CODA_VERSION", "1.2.2")
build = os.environ.get("CODA_BUILD_NUMBER", "")
if coda.get("version") != version or (build and coda.get("build") != build):
    coda["updatedAt"] = now
coda["version"] = version
if build:
    coda["build"] = build
coda["downloads"] = {"ios": base + "Coda-iOS.ipa", "mac": base + f"Coda-Mac-{version}-toolbox.zip"}
coda.setdefault("date", now[:10]); coda.setdefault("notes", "")
p.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print("update-notes.json coda", version, build)
