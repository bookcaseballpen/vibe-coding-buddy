# 构建 Vibe Coding Buddy

以下命令从仓库根目录运行。首次构建 Android 时需要联网下载插件和依赖。两端空壳都可以单独构建，无需准备语音模型。

## 运行测试

在仓库根目录运行以下命令。需要 Python 3 和 Git，测试全程离线。

```powershell
bun run test
```

不用 Bun 时，依次运行以下两条命令。

```powershell
python -I scripts/test_tinyasr_fetch.py
python -I scripts/test_repository.py
```

合并时还会运行 `bun run typecheck`，快速检查两份 JSON 清单。对应的 Python 命令是 `python -I scripts/check_manifests.py`。

## Android

准备 JDK 17 或 21、Android SDK Platform 36、Build Tools 36.0.0 和 Platform Tools。设置 `JAVA_HOME` 和 `ANDROID_HOME`，把 Platform Tools 加入 PATH。无需另装 Gradle：仓库自带 Gradle wrapper（`android/gradlew`、`android/gradlew.bat`，固定 Gradle 9.8.1 并校验发行包 SHA-256），首次运行会自动下载。

Android Gradle Plugin 9.4.1 内置 Kotlin 支持。Compose 编译器插件版本为 2.4.21。最低系统版本为 Android 10（API 29），首版原生库限定为 `arm64-v8a`。

`applicationId` 暂用 `io.github.bookcaseballpen.vibecodingbuddy`，待定，正式发布前确认。

```powershell
android/gradlew.bat -p android :app:assembleDebug
```

macOS 和 Linux 用 `android/gradlew -p android :app:assembleDebug`。以上组合（AGP 9.4.1、Kotlin 2.4.21、Gradle 9.8.1）已联网构建成功。

在启用 USB 调试并已授权的 arm64 手机上安装和启动。

```powershell
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.bookcaseballpen.vibecodingbuddy/.MainActivity
```

检查页面中央是否显示 Vibe Coding Buddy。

## 语音模型（TinyASR）

版本、四个资源的下载地址、大小和 SHA-256 锁定在 `third_party/tinyasr/manifest.json`，署名和许可见 `THIRD-PARTY-NOTICES.md`。模型文件不进仓库，下载到被 git 忽略的 `third_party/tinyasr/cache/`。需要 Python 3（只用标准库）。

```powershell
python -I scripts/tinyasr_fetch.py            # 下载缺少的文件并校验，约 125 MB
python -I scripts/tinyasr_fetch.py --verify   # 只校验缓存，不联网
python -I scripts/test_tinyasr_fetch.py       # 脚本测试（不联网）
```

哈希、大小不符或缓存文件被改动时，脚本报错并以非零退出码结束，不会悄悄覆盖。

## Windows

在 Windows 11 x64 上安装 .NET 10 LTS SDK。使用 PowerShell 构建解决方案并启动托盘程序。

```powershell
dotnet build windows/VibeCodingBuddy.slnx
dotnet run --project windows/VibeCodingBuddy/VibeCodingBuddy.csproj --no-build
```

在任务栏通知区域找到 Vibe Coding Buddy 图标。若图标折叠，展开隐藏图标。右键选择“退出”，确认图标消失且进程结束。
