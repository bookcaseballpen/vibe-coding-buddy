# 构建 Vibe Coding Buddy

以下命令从仓库根目录运行。首次构建 Android 时需要联网下载插件和依赖。两端空壳都可以单独构建，无需准备语音模型。

## 运行测试

在仓库根目录运行以下命令。需要 Bun 和 Git，测试全程离线。

```powershell
bun test
```

仓库检查包括许可证、构建指南链接、Git 忽略规则、跟踪文件和 TinyASR 清单。下载脚本测试另需 Python 3。找不到 Python 3 时，测试会显示跳过原因。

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

检查页面顶部是否显示 Vibe Coding Buddy 和 TinyASR 调试说明。没有先构建原生库时 APK 照样能构建，点“运行识别测试”会报 `LIBRARY` 错误；没有推送测试音频时按钮不可用。

## 语音模型（TinyASR）

版本、四个资源的下载地址、大小和 SHA-256 锁定在 `third_party/tinyasr/manifest.json`，署名和许可见 `THIRD-PARTY-NOTICES.md`。模型文件不进仓库，下载到被 git 忽略的 `third_party/tinyasr/cache/`。需要 Python 3（只用标准库）。

```powershell
python -I scripts/tinyasr_fetch.py            # 下载缺少的文件并校验，约 125 MB
python -I scripts/tinyasr_fetch.py --verify   # 只校验缓存，不联网
python -I scripts/test_tinyasr_fetch.py       # 脚本测试（不联网）
```

哈希、大小不符或缓存文件被改动时，脚本报错并以非零退出码结束，不会悄悄覆盖。

## Android 原生库（TinyASR）

`scripts/tinyasr_android_build.py` 从固定源码编出 `arm64-v8a` 的 `libtinyasr.so`（C API，feature `c-api`，release）和 JNI 封装 `libtinyasr_jni.so`（源码 `android/app/src/main/cpp/tinyasr_jni.c`），放进被 git 忽略的 `android/app/src/main/jniLibs/arm64-v8a/`，Gradle 直接打包。不安装 Rust、不改 PATH、不用 rustup：固定版本的工具链按固定 URL 下载，逐个校验 SHA-256 后放在被忽略的 `third_party/tinyasr/cache/android/`。需要 Python 3（只用标准库）和 Android NDK 28.2.13676358（`ANDROID_HOME` 下的 `ndk/28.2.13676358`，或设 `ANDROID_NDK_HOME`、传 `--ndk`）。目前只支持 Windows x64 主机。

```powershell
python -I scripts/tinyasr_android_build.py fetch    # 联网：下载并校验 Rust 和 TinyASR 源码（约 130 MB，解包后约 0.7 GB）
python -I scripts/tinyasr_android_build.py build    # 离线：cargo --offline 构建，再用 NDK clang 编 JNI
python -I scripts/tinyasr_android_build.py verify   # 离线：只核对缓存
python -I scripts/test_tinyasr_android_build.py     # 脚本测试（不联网）
```

固定的下载（URL 与 SHA-256 都写在脚本里）：

| 下载 | SHA-256 |
|---|---|
| `https://static.rust-lang.org/dist/2026-12-24/rustc-1.101.0-x86_64-pc-windows-gnullvm.tar.xz` | `d559b91431082b8a85b37962b3d21c65cc61ae06408ada69f8d1bd9ca75efc7f` |
| `https://static.rust-lang.org/dist/2026-12-24/cargo-1.101.0-x86_64-pc-windows-gnullvm.tar.xz` | `68b1137b0fb4af8e3f59e3b04c70a2a399cba65d22f3876b5b0af47c59e10c86` |
| `https://static.rust-lang.org/dist/2026-12-24/rust-std-1.101.0-aarch64-linux-android.tar.xz` | `6ab270a5352bf2eeeda50cb0071251e311f9c53f44614b13e85c91e1b55bef71` |
| `https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/<文件>`，24 个源码文件 | 每个文件的哈希见脚本 `TINYASR_SOURCES` |

Rust 的三个哈希取自 `https://static.rust-lang.org/dist/2026-12-24/channel-rust-stable.toml` 的 `xz_hash`（该清单自身的 SHA-256 为 `b750ac42a1da37e4f7cb272b27926dccfd7832a5c502ec5706a4bb9c6e1f441f`）。主机用 `x86_64-pc-windows-gnullvm`，不需要 MSVC；TinyASR 没有 build script 和过程宏，不为主机链接任何东西，所以不下载主机标准库。

- **依赖**：固定提交的 `Cargo.toml` 中 `[dependencies]` 为空（文件本身按哈希固定），没有要 vendor 的 crate，`cargo --offline` 只需源码。将来若上游加了依赖，要在 `fetch` 里加 `cargo vendor` 并固定 `Cargo.lock`。
- **链接**：rustc 以 NDK 的 `clang`（`--target=aarch64-linux-android29`）为链接器；两个库都加 `-z max-page-size=16384`，脚本检查每个 LOAD 段按 16 KiB 对齐，并去除符号、固定 soname、把构建目录从路径中去掉。
- **可复现**：在两个不同目录各构建一次，`libtinyasr.so` 逐字节相同，其 SHA-256 固定在脚本 `LIB_SHA256`（`2f97de5e…`）；构建结果不同就拒绝。JNI 封装是本仓库的源码，只打印哈希。
- `fetch` 之后，没有网络也能随时 `build`。缓存里保留了校验过的压缩包（`downloads/`），解包失败不必重新下载。

真机测试做法和结果见 [docs/benchmarks/2027-01-mi11lite.md](benchmarks/2027-01-mi11lite.md)（加载、线程、内存）和 [docs/benchmarks/2027-01-mi11lite-pipeline.md](benchmarks/2027-01-mi11lite-pipeline.md)（选语种、单模型、拼词、拦截）。`scripts/tinyasr_bench_summary.py` 把手机上拉下来的 `.jsonl` 汇总成表。

## Windows

在 Windows 11 x64 上安装 .NET 10 LTS SDK。使用 PowerShell 构建解决方案并启动托盘程序。

```powershell
dotnet build windows/VibeCodingBuddy.slnx
dotnet run --project windows/VibeCodingBuddy/VibeCodingBuddy.csproj --no-build
```

在任务栏通知区域找到 Vibe Coding Buddy 图标。若图标折叠，展开隐藏图标。右键选择“退出”，确认图标消失且进程结束。
