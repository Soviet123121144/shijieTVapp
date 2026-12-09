# 视界 TV

面向 Android 4.1 / API 16 电视设备的轻量 TVBox 配置播放器。

## 功能

- Java 原生 Activity / Fragment / View UI，完整遥控器方向键、确定键、返回键操作
- 首页、详情、全屏播放、搜索、收藏、历史、配置源管理
- TVBox JSON 配置：`sites`、`lives`、`parses`、`spider`、`flags`、`ijk`
- 普通 JSON CMS 与传统 XML CMS 的首页、搜索、详情、线路、选集解析
- `csp_` Spider JAR 下载、DexClassLoader 加载与常用 Spider 方法兼容层
- 本地 TVBox 代理（`127.0.0.1:9978-9998`），`/proxy` 转发到当前 Spider
- ExoPlayer 2.17.1 播放 HLS、DASH 与常见直链，支持自定义请求头
- SQLite 收藏与播放历史
- Android 4.1 下 TLS 1.2 尝试启用、HTTP 明文源支持
- 配置源按「源清单」自动新增 / 改名 / 下线，同步后按内容健康分自动选最优源
- 多仓（`storeHouse` / `urls` / 纯文本 / HTML 导航页）展开成多条子源，并持续跟随父仓增删
- 每条配置可单独指定「当前影源」（站点），选择持久化、重启保持；手选影源不可用时临时改用其他站点并在设置页标注
- 网盘类影源（播放地址是 `PAN1-` 这类非 http 标识）自动识别并换到能直连播放的站点，记住上次成功的站点，下次优先试它
- 同一局域网手机扫码录入配置接口
- 应用内检查更新、APK 流式下载与包名 / 签名 / SHA-256 校验
- Android TV Launcher 位图 Logo、横幅与 Leanback 启动入口
- 单 APK、minSdk 16、V1/V2 签名

## 代码结构

```text
app/src/main/java/com/shijie/tv
├── ui            Activity / Fragment / 自定义 View、皮肤与焦点处理
├── data          仓库层、SQLite、配置解析与源维护
├── net           CMS 与 HTTP 客户端
├── model         数据模型
├── tvbox         TVBox 兼容层、Spider 引擎、本地代理
├── pairing       局域网扫码配对与投屏控制服务
└── update        版本检查、APK 下载校验

app/src/main/java/com/github/catvod   Spider 基类兼容层
app/src/main/java/com/kkys/tvd1       站点解析实现
app/src/main/java/org/conscrypt       Android 4.1 TLS 兼容垫片
app/src/main/res                      布局、图标、主题与字符串
app/src/test/java                     单元测试
```

核心链路：

```text
Activity / Fragment / XML View
            |
ContentRepository / SourceRepository / LibraryDatabase
            |
TVBoxConfigParser / CMS client / SpiderEngine / Parse resolver
            |
HttpURLConnection / DexClassLoader / ExoPlayer / SQLite
```

## 构建

需要 JDK 17、Android SDK Platform 35、Build Tools 35 和 Gradle 8.9。

```powershell
$env:JAVA_HOME='C:\path\to\jdk17'
$env:ANDROID_SDK_ROOT='C:\path\to\android-sdk'
.\gradlew.bat assembleDebug
```

版本号与默认更新接口可在构建时覆盖：

```powershell
.\gradlew.bat assembleRelease `
  -PAPP_VERSION_CODE=3 `
  -PAPP_VERSION_NAME=0.3.0 `
  -PSHIJIE_UPDATE_URL=https://example.com/releases/stable
```

`-PSHIJIE_SOURCE_MANIFEST_URL` 用于覆盖配置源清单地址。应用每 24 小时检查一次更新，`update.json` 需包含 `versionCode`、`versionName`、`apkUrl`、`sha256`、`size`、`minSdk`、`notes`、`mandatory`，且 `versionCode` 严格递增。

当前发布 APK 使用 debug key 签名，仅适合实机验证；自动更新要求新 APK 与已安装版本 `applicationId` 与签名一致。

## 说明

应用只解析部署方提供的配置接口，不会主动到搜索引擎或影视站抓取地址。请仅添加你有权使用、可信的配置与媒体来源。
