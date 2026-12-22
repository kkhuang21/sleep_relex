# 睡前轻松时刻（Android 原生版 v1.0）

这是一个完整的原生 Android 应用工程（Kotlin + 原生精确闹钟 + 原生息屏前台音频服务 + 离线合成白噪音 + 原生中文 TTS 助眠引导 + 震动呼吸 + 国产机型权限一键直达）。

---

## 方式一：零配置云端 3 分钟自动生成 APK（推荐，无需安装 Android Studio）

本压缩包已经内置了 **GitHub Actions 自动打包脚本**（`.github/workflows/build-apk.yml`），只需上传即可让云端服务器免费帮你编译出可直接安装到手机的 `.apk` 文件：

1. 打开 [GitHub](https://github.com/) 并登录（没有账号可免费注册）。
2. 点击右上角 **「+」→「New repository」**，仓库名填 `shuiqian-relax`，保持默认，点击 **Create repository**。
3. 在新建的空仓库页面，点击 **uploading an existing file**（或用 Git 推送）：
   - 将本压缩包**解压后的所有文件与文件夹**（确保包含隐藏文件夹 `.github`、`app`、`build.gradle.kts`、`settings.gradle.kts`、`gradle.properties`）全部上传并点击 **Commit changes**。
   - *提示*：如果网页直接拖拽看不到 `.github` 文件夹，请先在电脑文件管理器打开「显示隐藏文件」，或在仓库顶部点击 **Actions → set up a workflow yourself** 把本包里 `.github/workflows/build-apk.yml` 的内容粘贴进去。
4. 点击仓库顶部的 **「Actions」** 标签页，你会看到「自动打包安卓 APK」正在运行（约 2–3 分钟变绿打勾）。
5. 点进这条绿色的构建记录，拉到页面最底部 **Artifacts**，点击下载 **`ShuiQianRelax-Android-APK`**。
6. 解压后得到 **`app-debug.apk`**，传到你的安卓手机上点击安装（若系统提示“未知来源应用”，允许即可）。

---

## 方式二：本地 Android Studio 直接运行到手机

1. 用 **Android Studio**（Ladybug 或以上版本，自带 JDK 17）打开解压后的文件夹。
2. 等待 Gradle Sync 完成。
3. 手机开启「USB 调试」连接电脑，点击顶部绿色运行按钮，或选择 **Build → Build Bundle(s) / APK(s) → Build APK(s)** 生成 `app-debug.apk`。

---

## 安装到手机后的首次 2 分钟设置（小米 / 华为 / OPPO / vivo）

打开 App 后切换到右下角 **「🛡️ 权限指南」**，App 会自动识别你的手机品牌，并直接提供**一键跳转系统设置**按钮：
1. 开启 **通知与锁屏提醒**
2. 开启 **精确闹钟权限**
3. 开启 **忽略电池优化**
4. 点击 **后台自启动管理** 按页面指引勾选允许自启动与后台运行
5. 回到首页点击 **「10 秒后测试锁屏真机提醒」**，立刻锁屏，验证 10 秒后是否准点唤醒提醒！
