# Lucent PS

**[中文](#中文) · [English](#english)**

---

## 中文

把 Photoshop 正在画的画布实时显示在 Android 手机或平板上。只需要 Photoshop 自带的“远程连接”,电脑上不用装任何东西。

**[下载最新版 APK](https://github.com/hirovv/lucent-ps/releases/latest)**(Android 8.0 或更新)

<p>
  <img src="docs/water-zh.png" width="195" alt="找到电脑:卡片像水缸一样被注满">
  <img src="docs/guide-zh.png" width="195" alt="Photoshop 设置教程">
  <img src="docs/live-zh.png" width="195" alt="实时画布">
</p>

### 能做什么

- **实时预览**:停笔后自动刷新,切换文档时跟着切换。可以随时暂停。
- **尽量不打扰 Photoshop**:默认传 JPEG,取图所需的脚本尽量短,连续作画时会主动降低刷新频率。
- **无损模式**(可选):停笔约 3 秒后再取一张无损图,这时 Photoshop 可能会短暂繁忙。
- **看图方式**:适合、填满、1:1,或用刻度尺自由缩放。横屏竖屏都可以,跟随设备方向。
- **自动查找电脑**:在局域网里搜索开着远程连接的 Photoshop。连接过的电脑会记住,点一下就能再连。
- **颜色**:画布页面只用灰色,不干扰你判断颜色。

界面有中文和英文,跟随系统语言。

### 需要什么

- Android 8.0 或更新的手机、平板
- 电脑上的 Photoshop。开发时用的是 Windows 上的 Photoshop 2026(27.7),其他版本和 macOS 没有测试过
- 两台设备在同一个局域网,电脑的防火墙允许 Photoshop 接受连接(TCP 端口 49494)

### 怎么用

1. 在 Photoshop 中打开“编辑 > 首选项 > 增效工具”。
2. 勾选“启用远程连接”,设一个至少 6 个字符的密码。
3. 打开 Lucent PS,点找到的电脑,输入同一个密码。没有自动找到时,手动输入首选项里显示的 IPv4 地址。

不用的时候,建议在 Photoshop 里关掉远程连接。

### 安全

Photoshop 远程连接的加密比较弱:密钥只由密码推算,盐值是固定的。收到过消息的人可以离线猜密码。所以请**只在信任的网络里使用,并且不要用在别处用过的密码**。

应用在这个前提下尽量小心:

- 搜索时只试探端口是否开着,不发送任何数据。
- 打开应用时不会自动连接。保存的密码不会自己发给新地址,必须由你确认。
- 网络变了以后不会自动重连。
- 只有选了“记住密码”才会保存。保存时用 Android 系统密钥库里的密钥加密,不参与备份。
- 发给 Photoshop 的脚本只读取画布信息和图像,不修改文档。
- 只申请网络权限,没有账号、统计和云服务。

### 自己构建

需要 JDK 21 和 Android SDK(Platform 37、Build Tools 37.0.0)。

```
./gradlew :app:assembleRelease
```

APK 在 `app/build/outputs/apk/release/`。它用你本机的调试密钥签名,所以不能覆盖安装在另一台电脑上构建的版本。

运行测试(用一个模拟的 Photoshop,不需要真机):

```
./gradlew :app:testDebugUnitTest
```

### 目录

| 位置 | 内容 |
| --- | --- |
| `app/` | 应用,Kotlin + Jetpack Compose |
| `app/.../ps/` | Photoshop 远程连接协议,以及在 Photoshop 里运行的脚本 |
| `app/.../ui/Tank.kt` | 注水动画的水面模拟(一维浅水方程) |

### 许可证

Copyright (C) 2026 hirovv

本项目以 [GNU Affero 通用公共许可证](LICENSE) 第 3 版或(由你选择)任何更新的版本发布(AGPL-3.0-or-later)。你可以使用、修改和再发布它;发布修改版,或把修改版作为网络服务提供给别人使用时,必须以同样的许可证公开源码。本软件不提供任何担保。

本项目与 Adobe 无关。Photoshop 是 Adobe 的商标。

---

## English

See the canvas you are working on in Photoshop live on an Android phone or tablet. It uses the remote connection built into Photoshop, so there is nothing to install on the computer.

**[Download the latest APK](https://github.com/hirovv/lucent-ps/releases/latest)** (Android 8.0 or newer)

<p>
  <img src="docs/water-en.png" width="195" alt="A computer is found: its card fills up like a tank of water">
  <img src="docs/guide-en.png" width="195" alt="Where to find the settings in Photoshop">
  <img src="docs/live-en.png" width="195" alt="The live canvas">
</p>

### What it does

- **Live preview**: refreshes when you pause, and follows you to another document. You can stop it at any time.
- **Stays out of Photoshop's way**: it asks for JPEG by default, keeps its scripts short, and refreshes less often while you paint without a break.
- **Lossless mode** (optional): fetches a lossless picture about 3 seconds after you pause. Photoshop may be busy for a moment then.
- **Viewing**: fit, fill, 1:1, or any zoom with a ruler. Works upright and sideways, following the device.
- **Finds your computer**: searches the local network for Photoshop with remote connections turned on. Computers you have used are remembered and connect with one tap.
- **Neutral**: the canvas screen is grey only, so it does not affect how you see colours.

The interface is in English and Chinese, following the system language.

### What you need

- A phone or tablet with Android 8.0 or newer
- Photoshop on a computer. It was developed with Photoshop 2026 (27.7) on Windows. Other versions and macOS are untested
- Both devices on the same local network, and a firewall that lets Photoshop accept connections (TCP port 49494)

### How to use it

1. In Photoshop, open Edit > Preferences > Plugins.
2. Turn on Enable Remote Connections and set a password of at least 6 characters.
3. Open Lucent PS, tap the computer it found and enter the same password. If it finds none, type the IPv4 address shown in the preferences.

Turn remote connections off in Photoshop when you do not need them.

### Security

The encryption of Photoshop's remote connection is weak: the key comes from the password alone, with a fixed salt. Anyone who has received a message can try to guess the password offline. So **use it only on networks you trust, with a password you use nowhere else**.

Within these limits, the app is careful:

- Searching only checks whether the port is open. It sends no data.
- It does not connect by itself when it starts. A saved password goes to a new address only after you confirm it.
- It does not reconnect by itself once the network has changed.
- The password is saved only if you choose Remember password. It is encrypted with a key in the Android key store and left out of backups.
- The scripts it sends to Photoshop only read canvas details and pictures. They do not change documents.
- It asks for network access only. There are no accounts, no analytics and no cloud service.

### Building

You need JDK 21 and the Android SDK (Platform 37, Build Tools 37.0.0).

```
./gradlew :app:assembleRelease
```

The APK is in `app/build/outputs/apk/release/`. It is signed with the debug key of your computer, so it cannot be installed over a version built on another one.

To run the tests, which use a simulated Photoshop and need no device:

```
./gradlew :app:testDebugUnitTest
```

### What is where

| Place | Contents |
| --- | --- |
| `app/` | The app, in Kotlin and Jetpack Compose |
| `app/.../ps/` | Photoshop's remote connection protocol, and the scripts that run inside Photoshop |
| `app/.../ui/Tank.kt` | The water simulation of the entrance animation (1-D shallow water equations) |

### License

Copyright (C) 2026 hirovv

This project is released under the [GNU Affero General Public License](LICENSE), version 3 or (at your option) any later version (AGPL-3.0-or-later). You may use, change and redistribute it; if you distribute a changed version, or let others use one over a network, you must offer them its source under the same license. It comes without any warranty.

This project is not affiliated with Adobe. Photoshop is a trademark of Adobe.
