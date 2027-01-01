# Vibe Coding Buddy

Whisper to your AI coder. Your phone becomes a close-talk mic: speak quietly, on-device TinyASR turns it into text locally, and a lightweight desktop receiver pastes it into your editor.

- Whisper mode: speak quietly close to the phone, office-friendly
- One-tap home-screen widget, no need to open the app
- No drivers, no cloud, Chinese-English code-switching

## 项目结构

- [android/](android/) 手机端，当前显示应用名称。
- [windows/](windows/) Windows 接收端，当前提供托盘图标和退出菜单。
- [protocol/](protocol/) 局域网配对与听写协议规范、测试向量的预留目录。
- [docs/](docs/) 构建说明和 [v0.1 开发计划](docs/plan.md)。

## 构建

两端的环境配置、构建命令和启动检查见 [构建指南](docs/build.md)。
