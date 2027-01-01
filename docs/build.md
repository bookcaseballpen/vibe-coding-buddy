# 构建 Vibe Coding Buddy

以下命令从仓库根目录运行。首次构建 Android 时需要联网下载插件和依赖。两端空壳都可以单独构建，无需准备语音模型。

## Android

准备 JDK 17 或 21、Gradle 9.8.1、Android SDK Platform 36、Build Tools 36.0.0 和 Platform Tools。设置 `JAVA_HOME` 和 `ANDROID_HOME`，把 Gradle 与 Platform Tools 加入 PATH。项目使用系统安装的 Gradle。

Android Gradle Plugin 9.4.1 内置 Kotlin 支持。Compose 编译器插件版本为 2.4.21。最低系统版本为 Android 10（API 29），首版原生库限定为 `arm64-v8a`。

`applicationId` 暂用 `io.github.bookcaseballpen.vibecodingbuddy`，待定，正式发布前确认。

```powershell
gradle -p android :app:assembleDebug
```

在启用 USB 调试并已授权的 arm64 手机上安装和启动。

```powershell
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.bookcaseballpen.vibecodingbuddy/.MainActivity
```

检查页面中央是否显示 Vibe Coding Buddy。

## Windows

在 Windows 11 x64 上安装 .NET 10 LTS SDK。使用 PowerShell 构建解决方案并启动托盘程序。

```powershell
dotnet build windows/VibeCodingBuddy.slnx
dotnet run --project windows/VibeCodingBuddy/VibeCodingBuddy.csproj --no-build
```

在任务栏通知区域找到 Vibe Coding Buddy 图标。若图标折叠，展开隐藏图标。右键选择“退出”，确认图标消失且进程结束。
