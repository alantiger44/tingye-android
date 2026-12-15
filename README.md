# 听页 · 安卓版

在 App 里打开小说网页、论文或本机书籍，用 Fish Audio 的云端声音朗读正文（一律使用免费模型）。

- 打开章节页后底部自动出现播放条，正在读的段落会高亮，读完自动接下一章
- 用安卓前台服务播放：锁屏、切到别的应用都能连续听，通知栏和锁屏可以暂停、切段
- 首次使用填自己的 Fish Audio API Key；可以用内置样音复刻平静男声，也可以直接用声音库
- 声音库：按类别（轻松幽默、论文讲解、新闻播音、英文论文等）浏览、搜索、试听、添加 Fish Audio 公共声音，也能粘贴声音 ID
- 对话声音：引号里的人物对话可以换成另一个声音，旁白不变
- 也能读论文和文章：arXiv 网页版、百科、博客、新闻；网页里点到的 PDF 会自动提取文字（跳过公式、页眉页脚、参考文献）
- 本机书籍：打开手机里的 TXT、EPUB、DOCX、PDF，自动分章
- 在别的浏览器里看到小说，可以「分享」→「听页」直接打开

PDF 文字提取使用 Mozilla 的 pdf.js（Apache-2.0，见 app/src/main/assets/pdfjs/LICENSE）

## 下载

每次推送到 main 分支，GitHub Actions 会自动打包，在 Releases 里发布 `tingye.apk`。
固定下载地址（永远是最新版）：`https://github.com/<你的用户名>/tingye-android/releases/latest/download/tingye.apk`

安装时需要在手机上允许「安装未知来源应用」。安装包使用仓库里的固定签名（`app/tingye.jks`），新版本可以直接覆盖安装。

## 说明

- 朗读的文字会发送到 Fish Audio 合成；Key 只保存在手机上，不在代码里
- 只使用免费模型（s3-pro-free），不会扣费，高峰期可能排队
