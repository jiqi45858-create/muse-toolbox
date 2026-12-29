# 暮色工具箱

个人工具箱应用，97 个工具：头像壁纸、影视大全、短剧、电台、设备信息、芯片排行等。数据保存在本机。LX 工作室出品。

- 官网宣传页（官方链接）：https://rawcdn.githack.com/jiqi45858-create/muse-toolbox/b1dc2eb3cace63acaf3647f6e21d0fa4e2c74f42/official.html （PPT 式介绍 + 下载按钮，下载指向 Releases 最新版；链接固定到提交号，是因为 rawcdn 对 main 分支路径有长缓存、实测仍停在旧版 v3.26，固定提交号可确保打开的就是当前版，官网改版时同步更新此链接的提交号）
- 官网分享链接：暂用上面的官方链接（is.gd 短链用户浏览器打不开，已弃用；国内托管线路确定后替换 index.html 里 SHARE_DOWNLOAD_URL 一处常量）
- 官网备用链接：https://htmlpreview.github.io/?https://raw.githubusercontent.com/jiqi45858-create/muse-toolbox/main/official.html
- 注：旧 `raw.githack.com` 链接已作废——在手机上会先跳到 rawgit.hack 拦截页，随后被浏览器拒绝打开；请改用上面的 rawcdn 官方链接（生产 CDN，无拦截页）或备用链接。
- 网页版：https://rawcdn.githack.com/jiqi45858-create/muse-toolbox/main/index.html
- 安卓安装包：见 Releases 的 Muse-Toolbox.apk（v3.29）

## 发版清单（每次发版逐项做）

1. `index.html` 改 `APP_VERSION` / `APP_VERSION_CODE`，同步 android assets 与 `build.gradle` 版本。
2. `update.json` 改版本号与 changelog（新增/删除/修复），downloadUrl 保持现有下载源。
3. **`official.html` 同步版本号**：改文件底部脚本里唯一的 `APP_VERSION` 常量（如有新功能/新数据，顺手更新对应宣传节）；页面也会自动拉 `update.json` 校准显示版本，但常量必须跟着改。
4. 本 README 的安装包版本号同步。
5. 推送 GitHub main，确认 Actions 打包成功、Releases 的 `apk-latest` 已更新。
6. 抽查官网链接与下载按钮（能打开、能下载）；官网改版后同步更新官方链接提交号，并重新生成分享短链。
