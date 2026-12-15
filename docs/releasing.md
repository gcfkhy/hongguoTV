# Android 正式签名与升级

## 第一次切换签名

从使用项目新密钥签名的 1.1.16 正式包开始，应用 ID 固定为 `app.guo.duanjumobile`。原来的 1.1.14 和早期用开发机调试密钥签名的 1.1.16 使用其他证书。Android 会拒绝直接覆盖。若必须保留原安装及全部数据，请保留旧版，找回原签名私钥后再处理。参见 [Android 应用签名说明](https://developer.android.com/studio/publish/app-signing)。

接受一次性迁移时，请在旧版打开「我的 → 右上角设置 → 导出备份」，将 JSON 存在系统的「下载」或「文档」目录，先确认文件已成功保存。备份包含历史、收藏、点赞和追更。**登录状态和离线视频不能恢复**。确认可以接受后，再卸载旧签名版本，安装新正式包，在同一位置选择「导入合并」。以后递增 `versionCode`，继续使用同一签名即可覆盖更新。

## 换电脑打包

仓库中保存加密的 `signing/hongguo-mobile.p12` 和公开的证书指纹 `signing/release.sha256`。正式版别名固定为 `hongguo-mobile`。不要在其他电脑上重新生成密钥，不要将密码写入源码、命令行或日志。

### 通过 GitHub Actions 打包

1. 将需要打包的源码推送到 `main`。在 [Android 正式签名打包](https://github.com/gcfkhy/hongguoTV/actions/workflows/android-release.yml) 中选择 **Run workflow** 和 `main`。需要仓库写入权限。
2. 默认只执行测试、打包和校验。需要下载时勾选「提供 APK 下载」。成功后在本次运行的 Artifacts 中下载 `hongguo-mobile-release`，解压得到 `app-release.apk`。下载保留 1 天。[公开仓库中，登录并具备读取权限的人都能下载](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/download-workflow-artifacts)。仅限自己使用的 APK 请在本机构建。
3. 工作流仅在正式打包步骤读取仓库的 Actions Secret `HONGGUO_SIGNING_PASSWORD`。无需在其他电脑输入密码。仅授权可信人员写入仓库，尤其要审查工作流和构建脚本的修改。

### 在本机构建

通过安全渠道将原电脑的 `~/.android/guo-duanju-mobile/release.password` 复制到本机用户主目录的相同位置，限制为仅本人可读。Windows 下对应 `%USERPROFILE%\.android\guo-duanju-mobile\release.password`。若配置了环境变量 `HONGGUO_SIGNING_PASSWORD`，优先使用该变量。请另外安全备份密码和加密密钥，GitHub 的密钥设置页面无法取回原密码。

按 [README 的构建说明](../README.md#构建) 安装 JDK 和 Android SDK，在仓库根目录运行以下命令。macOS 或 Linux 上将 `.\gradlew.bat` 换成 `./gradlew`。

```powershell
.\gradlew.bat :app:verifyReleaseSigning :app:testDebugUnitTest :app:assembleRelease
```

输出为 `app/build/outputs/apk/release/app-release.apk`，手机和平板共用。缺少密码、密码错误或证书指纹不符都会使构建失败，请勿分发之前遗留的旧包。仅调试可用 `:app:assembleDebug`，包名为 `app.guo.duanjumobile.debug`，不需要正式密钥。

### 核对成品

```powershell
& "$env:ANDROID_HOME\build-tools\37.0.0\apksigner.bat" verify --print-certs app/build/outputs/apk/release/app-release.apk
Get-Content signing/release.sha256
```

确认验签成功，且唯一的证书 SHA-256 与文件内容相同。每次发版递增 `app/build.gradle.kts` 中的 `versionCode`，更新 `versionName` 和更新日志。发布前在已安装同签名版本的设备上验证覆盖更新、记录保留和播放。
