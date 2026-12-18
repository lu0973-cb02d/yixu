# 弈叙 iPhone 版（试装阶段）

这里没有另写一套界面：`build.gradle.kts` 里列出的安卓界面源文件原样编译成 iPhone 程序（Compose Multiplatform），棋规和电脑玩家来自 `shared`。

- `src/iosMain/kotlin/shims/`：安卓和 Java 接口的小替身（设置存储、时钟、画字、震动、提示条、返回手势），只实现界面真正用到的部分。
- `src/iosMain/kotlin/com/kc/board/`：iPhone 自己的入口、声音、系统外观；`NotYet.kt` 是试装版还没有的功能（联机、聚会、自选图片、AI 模型）。
- 界面里只属于某一个系统的代码，安卓放在 `app/.../ui/Platform.kt`、`SystemLook.kt`、`StudioSoundPool.kt`、`ProfileImages.kt`，这里有同名或对应的一份。

## 构建

平时的安卓构建不包含这个模块，加 `-Pkboard.ios` 才会启用。

- 检查能否编译：`./gradlew -Pkboard.ios :ios:compileKotlinIosSimulatorArm64`
- 成品只能在 Mac 上生成：`.github/workflows/ios.yml` 在 GitHub 的 Mac 上编译，打出未签名的 `yixu-ios-unsigned.ipa`，并在 iPhone 模拟器里运行、截图。

安装包没有签名，需要用 SideStore 一类的工具以自己的 Apple ID 签名后安装。
