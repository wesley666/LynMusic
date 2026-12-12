# Gradle 9 构建与测试

项目使用 Gradle 9.6.0、AGP 9.4.1、Kotlin／Compose Compiler 2.5.0、KSP 2.3.12 和 JDK 21。
请将 `JAVA_HOME` 指向 JDK 21，确保 Gradle 和 Android 单元测试使用一致的 Java 版本。
Compose Multiplatform 与 Material 3 均为 1.13.0，Hot Reload 为 1.3.0，Navigation 3 UI 为 1.2.0。
其他依赖包括 Coil 3.7.0、Ktor 3.6.2、kotlinx.serialization 1.13.0、Room 2.8.5、SQLite 2.7.1 和 Robolectric 4.18.1。

全部 16 个 Android 模块使用 compileSdk 37.1 和 minSdk 24（Android 7.0），三个应用保留 targetSdk 36。
SDK 主次版本由 `gradle/libs.versions.toml` 统一配置。使用 SDK Manager 或 `sdkmanager "platforms;android-37.1"` 安装平台，NDK 版本为 28.2.13676358。
本地使用 Gradle 默认 worker 上限，Android 构建与全量测试 CI 使用两个 worker。

## 模块入口

- 手机／平板：`androidApp`，使用内置 Kotlin和 Android Application 插件。
- PC：`composeApp` 的 JVM 目标；保留 Windows、Linux、macOS 打包及 macOS 系统媒体控制桥接。
- TV／车机：`tvApp`／`automotiveApp`。
- Android/JVM 共享库：使用 `com.android.kotlin.multiplatform.library` 和 `kotlin.android {}`。
- `composeApp` 的 Android 部分是库，保留 `Platform.android.kt`；Activity、Application 和应用资源由 `androidApp` 持有。

三个应用保留原 applicationId、组件类名、版本、签名规则、ABI 分包和 APK 名称。
TV 与车机继续复用手机入口的 Android 图标、备份和歌词分享资源。

## 构建

```shell
./gradlew :androidApp:assembleDebug :androidApp:assembleRelease
./gradlew :tvApp:assembleDebug :tvApp:assembleRelease
./gradlew :automotiveApp:assembleDebug :automotiveApp:assembleRelease
./gradlew :composeApp:run
./gradlew :composeApp:packageReleaseDistributionForCurrentOS
```

Windows 使用 `gradlew.bat`。Android APK 位于各应用模块的 `build/outputs/apk/`。
桌面安装包位于 `composeApp/build/compose/binaries/main-release/` 下的 `dmg`、`pkg`、`msi` 或 `deb` 目录。
手机入口的旧 `composeApp:assembleDebug`／`assembleRelease` 命令已移除。

### 桌面端启动与打包

Release 打包关闭 ProGuard，默认启用 JDK 21 的 `AppCdsPrebuild`。打包时，Compose 插件通过
`-Dcompose.aot.training-run=true` 启动独立预热流程。预热只绘制启动页，首帧绘制后退出，最长等待 30 秒。
该流程跳过应用偏好读取、单实例锁、曲库数据库和播放器初始化。运行时若无法加载归档，JVM 可以按常规方式启动。

```shell
# 无显示器的 Linux 构建机需安装 Xvfb 和 xauth
xvfb-run -a ./gradlew :composeApp:packageReleaseDistributionForCurrentOS
# 关闭 AppCDS，仍使用相同的 Release 打包配置
./gradlew :composeApp:packageReleaseDistributionForCurrentOS -Plyn.desktop.appCds=false
```

macOS Metal 和 Windows Direct3D 默认启用同步窗口缩放。需要排查渲染问题时，可分别通过 JVM 参数
`-Dskiko.rendering.macos.metalSynchronousLiveResize=false` 或
`-Dskiko.rendering.windows.direct3DSynchronousLiveResize=false` 关闭。

## 全量单元测试

```shell
./gradlew clean fullTest --no-build-cache --continue --warning-mode all
```

`fullTest` 同时连接所有 JVM、Android-KMP host 和普通 Android Debug／Release 测试，需主动执行；根 `check` 不再依赖此任务。
各任务最低执行数见根目录 `build.gradle.kts` 的 `fullTest` 配置。Android-KMP 库的 host 测试只运行一套。
Android 离线播放解析测试同时覆盖 API 24 和 35，验证 Room 读写、文件解析和三种语言下的错误消息。

任务检查有用例模块的最少执行数、失败和跳过情况，避免漏接源集后以零测试通过。
有意没有测试源码的任务可以是 `NO-SOURCE`。车机 UI 的本地化断言辅助函数仅属于 `jvmTest`。
覆盖汇总及逐项用例清单位于 `build/reports/fullTest/summary.tsv` 和 `cases.tsv`。
新增测试无需降低现有基线；移动测试到其他模块时应同步审查任务映射和覆盖清单。

共享资源夹具只接入 `commonTest`、`jvmTest` 和 `androidHostTest`，
host 测试显式启用 Android 资源，使用 Robolectric SDK 35 并初始化 Compose 资源读取器。
普通 Android 模块通过 `android.onlyEnableUnitTestForTheTestedBuildType=false` 保留两种构建类型的单测。

## 验收

- KSP 必须实际生成 Android/JVM Room 实现；数据库版本、schema 身份哈希和 DDL 保持基线。
- Lint 默认随应用 assemble 执行。若在 `local.properties` 中关闭了联动，需显式执行各应用的 `lintDebug` 和 `lintRelease`。同时验证配置缓存创建、复用及增量构建。
- 每个 Android 应用、每种构建类型保留 ARM64、ARMv7、通用 APK，核对 Manifest、资源和原生库。
- 签名未配置时保留未签名产物，完整配置时签名，缺项时报错。
- 检查生产产物没有测试夹具／Robolectric，Android 类路径没有桌面页面和 VLCJ。
- 在对应平台验证安装、旧数据升级、播放、后台控制、导航、三种语言及歌词分享。
- Windows、Linux、macOS 的安装包须由对应操作系统构建；设备和操作系统验证结果单独记录。

测试工作流仅支持手动触发，运行全量测试和各桌面平台 JVM 测试并上传报告。
PR、普通推送和标签发布均不会自动触发测试；标签发布保留原有构建、Lint 和打包流程。
本地 `fullTest`／`check` 入口保留，按需主动执行。
