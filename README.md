<p align="center">
  <img src="docs/icon.png" width="96" alt="映集图标">
</p>
<h1 align="center">映集 TV</h1>
<p align="center">用电视遥控器翻看飞牛相册里的照片、视频和共享相册。</p>
<p align="center">Android TV 8.0+ · 0.3.6 · 非官方客户端</p>

<p align="center"><a href="https://github.com/Liyi1998/Yingji-TV/releases/download/v0.3.6/Yingji-TV-0.3.6.apk">下载 0.3.6 通用 APK</a> · <a href="https://github.com/Liyi1998/Yingji-TV/releases/latest">最新版本和校验文件</a></p>

![映集 TV 的离线风景影集，按日期排列照片](docs/gallery.png)

## 开始浏览

将 APK 传到电视，在文件管理器中打开安装。已安装本仓库发布的 0.3.0 或 0.3.5，可直接覆盖升级。首次安装如需授权，请只允许用于安装的文件管理器，安装完成后可关闭授权。

第一次打开时，选择 **体验风景影集** 就能用遥控器试用照片墙、全屏浏览和幻灯片，无需账号或 NAS。

要查看自己的相册，请确认电视能访问已启用飞牛相册的 NAS。填写飞牛服务地址和账号，优先使用具备可信证书的 HTTPS 地址，例如 `https://nas.example.com`。使用 HTTP 时，请仅在可信的局域网内连接。

- **照片** 按日期浏览照片和视频。
- **相册** 打开当前账号的个人相册。
- **共享** 在「与我共享」和「我的共享」之间切换。可见内容取决于服务端授权。

映集用于浏览，不提供上传、删除或修改共享权限的操作。视频播放能力取决于电视支持的编码格式。飞牛相册接口更新后可能需要适配。

## 遥控器

| 场景 | 按键 | 操作 |
| --- | --- | --- |
| 照片墙 | 方向键、确定 | 移动焦点、打开照片或相册 |
| 照片墙 | 选中视频后按确定 | 直接播放视频 |
| 照片墙 | 频道加减或翻页键 | 快速翻页 |
| 全屏 | 左、右 | 切换上一张或下一张 |
| 全屏 | 确定 | 切换幻灯片播放状态，或控制视频播放 |
| 实况照片 | 确定 | 播放动态片段，结束后回到静态图 |
| 视频播放或暂停中 | 上 | 顺时针旋转 90°，在本机记住这段视频的方向 |
| 全屏 | 下 | 查看信息 |
| 浏览中 | 返回 | 关闭全屏或回到上一级 |

## 视频与实况照片

支持飞牛相册识别的部分 HEIC 搭配 MOV 的实况照片，以及部分内嵌短视频的动态照片。内嵌格式需要读取原图，文件上限为 48 MiB。识别和播放效果取决于文件格式、飞牛返回的信息及电视解码能力。

在「设置 → 视频色彩」中选择播放方式，下次打开视频生效。

- **跟随缩略图（保留原生 HDR）** 为默认选项。优先保留电视原生 HDR 输出。需要转换的画面会在本机对比开头几帧与缩略图，匹配可靠时适度提亮或增彩。
- **跟随缩略图（HDR 转 SDR）** 适合原生 HDR 显示偏暗时尝试。针对识别到 HDR 信息且有缩略图的视频，转换后再比较颜色。
- **标准** 关闭缩略图色彩补偿。

旋转视频时，部分电视需要将 HDR 转为 SDR。上述调整仅影响播放画面，不会改写相册原件。

## 从源码构建

安装 JDK 17、Android SDK Platform 34、NDK 27.2.12479018 和 CMake 3.22.1。使用 Android Studio 打开仓库根目录，或在已设置 `ANDROID_HOME` 的终端运行 Gradle Wrapper。

**Windows**

```powershell
.\gradlew.bat assembleDebug
```

**macOS 或 Linux**

```sh
./gradlew assembleDebug
```

调试包输出到 `app/build/outputs/apk/debug/app-debug.apk`，包名为 `cn.shiguang.tv.preview`。连接已授权的电视或模拟器后，可用以下命令安装。

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

构建正式版时运行 `assembleRelease`，再使用自己的密钥签名。正式版包名为 `cn.shiguang.tv`。

## 隐私与素材

应用通过 Android Keystore 保护本地登录会话。共用电视时，建议使用权限合适的账号，离开前在设置中退出登录。提交问题时，请遮挡服务器地址、账号、私人影像和会话信息。

截图展示内置的离线影集。16 张演示照片的作者、来源和 CC0 声明见 [照片来源清单](PHOTO-CREDITS.txt)。
