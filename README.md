# 暮色工具箱

个人工具箱应用，很多常用小工具：头像壁纸、影视、短剧、电台、设备信息等。数据保存在本机。LX 工作室出品。

- 官网宣传页（官方链接）：https://jiqioffice-lx.ms.show （魔搭创空间部署，简洁介绍 + 下载按钮，下载指向 Releases 最新版；官网改版后需重新上传 official.html 到创空间并部署）
- 官网分享链接：https://jiqioffice-lx.ms.show（index.html 分享文案常量 SHARE_DOWNLOAD_URL 同步此链接）
- 网页版：https://jiqioffice-lx.ms.show/toolbox.html
- 安卓安装包：见 Releases 的 Muse-Toolbox.apk（v3.57）

## 发版清单（每次发版逐项做）

1. `index.html` 改 `APP_VERSION` / `APP_VERSION_CODE`，**同时改早期更新脚本的 `CUR={version,code}` 与页面版本号显示**（漏改 CUR 会导致更新弹窗反复提示同一版本，v3.48 修复过一次），同步 android assets 与 `build.gradle` 版本。
2. `update.json` 改版本号与 changelog（新增/删除/修复），downloadUrl 保持现有下载源。
3. **`official.html` 同步版本号**：改文件底部脚本里唯一的 `APP_VERSION` 常量（如有新功能/新数据，顺手更新对应宣传节）；页面也会自动拉 `update.json` 校准显示版本，但常量必须跟着改。
4. 本 README 的安装包版本号同步。
5. 推送 GitHub main，确认 Actions 打包成功、Releases 的 `apk-latest` 已更新。
6. 抽查官网链接与下载按钮（能打开、能下载）；官网改版后重新上传 official.html 到魔搭创空间部署，官方链接不变。
大家好由于暮色工具箱bug过多先下架修复，敬请期待