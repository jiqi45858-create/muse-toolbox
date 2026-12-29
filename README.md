# 暮色工具箱

个人工具箱应用，97 个工具：头像壁纸、影视大全、短剧、电台、设备信息、芯片排行等。数据保存在本机。LX 工作室出品。

- 官网宣传页：`official.html`（PPT 式介绍 + 下载按钮，下载走国内镜像指向 Releases 最新版）
- 网页版：打开 index.html
- 安卓安装包：见 Releases 的 Muse-Toolbox.apk（v3.28）

## 发版清单（每次发版逐项做）

1. `index.html` 改 `APP_VERSION` / `APP_VERSION_CODE`，同步 android assets 与 `build.gradle` 版本。
2. `update.json` 改版本号与 changelog（新增/删除/修复），downloadUrl 保持国内镜像。
3. **`official.html` 同步版本号**：改文件底部脚本里唯一的 `APP_VERSION` 常量（如有新功能/新数据，顺手更新对应宣传节）；页面也会自动拉 `update.json` 校准显示版本，但常量必须跟着改。
4. 本 README 的安装包版本号同步。
5. 推送 GitHub main，确认 Actions 打包成功、Releases 的 `apk-latest` 已更新。
6. 抽查官网链接与下载按钮（不开 VPN 能打开、能下载）。
