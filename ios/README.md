# 弈叙 iPhone 版

这里没有另写一套界面：`build.gradle.kts` 里列出的安卓界面源文件原样编译成 iPhone 程序（Compose Multiplatform），棋规和电脑玩家来自 `shared`。

- `src/iosMain/kotlin/shims/`：安卓、Java、OkHttp 和 org.json 接口的小替身（设置存储、时钟、画字、图片、震动、提示条、返回手势、网络请求），只实现界面真正用到的部分。
- `src/iosMain/kotlin/com/kc/board/`：iPhone 自己的入口、声音、系统外观、局域网和蓝牙联机、房间签名、证书校验、相机扫码和图片处理。
- 界面里只属于某一个系统的代码，安卓放在 `app/.../ui/Platform.kt`、`SystemLook.kt`、`StudioSoundPool.kt`、`ProfileImages.kt`、`RoomQrImages.kt`、`RoomScan.kt`、`RoomsAccess.kt`、`net/NetPlatform.kt`、`online/OnlineHttp.kt`、`online/AiKeySeal.kt`，这里有同名或对应的一份。

## 构建

平时的安卓构建不包含这个模块，加 `-Pkboard.ios` 才会启用。

- 检查能否编译：`./gradlew -Pkboard.ios :ios:compileKotlinIosSimulatorArm64`
- 成品只能在 Mac 上生成：`.github/workflows/ios.yml` 在 GitHub 的 Mac 上编译，打出未签名的 `yixu-ios-unsigned.ipa`，并在 iPhone 模拟器里运行、截图；`server.sh` 在同一台 Mac 上临时起一台服务器，测联网房间。
- 交付安装包之前跑一次 `.github/workflows/ios-phones.yml`：按 `phones.json` 里列的系统和机型，用正式编译版打完整的牌局和棋局，杀掉重开、切后台、断线重连、转屏、覆盖升级、两台手机同桌（`phones.sh`，用例在 `uitest/`）。
- 安卓应用自己的单元测试（`app/src/test`）也会用苹果编译器跑一遍，在 `:ios:iosSimulatorArm64Test` 里。

安装包没有签名，需要用 SideStore 一类的工具以自己的 Apple ID 签名后安装。
