# 追个漫 安卓 TV 版（`zhuigeman-tv/`）

来源：基于开源项目 [004124/AnimeRepublic](https://github.com/004124/AnimeRepublic) 的追个漫自带源接口重写，原始链接：https://github.com/004124/AnimeRepublic 。电视端交互借鉴成熟安卓 TV 开源方案（遥控器焦点优先、Media3/ExoPlayer 内核）。

- 首页海报墙：最新 + 分类，滚动到底自动加载下一页
- 搜索、详情选集、多线路切换、收藏、观看历史（继续看）
- 播放：Media3/ExoPlayer（HLS），遥控器左右快退/快进 10 秒、OK 暂停/播放、菜单键下一集；播放失败自动换线路（非 H265 优先）
- 按剧记忆跳过片头/片尾（详情页 ±10 秒调整），片尾自动下一集；进度每 5 秒本地保存
- 弹幕暂未加，先保证能播
- 最低安卓 5.0（API 21），电视盒子/安卓 TV/投影仪遥控器操作

编译：推到 GitHub 后 Actions（`build-tv.yml`）自动编译，产物 `zhuigeman-tv.apk` 更新到 latest Release；本地需 JDK 17 + Android SDK，在本目录跑 `gradle assembleRelease`。
