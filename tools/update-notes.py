#!/usr/bin/env python3
"""编译后刷新 update-notes.json 的构建时间与下载地址(保留 notes 说明)。
工作流在上传 latest 后调用; 内容没变不写。提交用 [skip ci] 防死循环。"""
import datetime, json, pathlib, re
p = pathlib.Path(__file__).resolve().parent.parent / "update-notes.json"
data = json.loads(p.read_text(encoding="utf-8")) if p.exists() else {}
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
base = "https://gh-proxy.com/https://github.com/Xiasiyu123/toolbox/releases/download/latest/"
for key, ios, mac in [("zhuigeman", "zhuigeman-iOS.ipa", "zhuigeman-Mac.dmg"),
                      ("coda", "Coda-iOS.ipa", "Coda-Mac-1.2.1-toolbox.zip")]:
    sec = data.setdefault(key, {})
    sec["updatedAt"] = now
    sec["downloads"] = {"ios": base + ios, "mac": base + mac}
    sec.setdefault("date", now[:10]); sec.setdefault("notes", "")
pbx = (p.parent / "kanime/AnimeRepublic.xcodeproj/project.pbxproj").read_text(encoding="utf-8")
m = re.search(r"MARKETING_VERSION = ([0-9.]+);", pbx)
if m:
    data["zhuigeman"]["version"] = m.group(1)
p.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print("update-notes.json updatedAt", now)
