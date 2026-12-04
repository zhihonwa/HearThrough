# Project rules

## APK output

- 编译好的 APK 必须放在项目根目录的 `dist/` 下。
- 命名规范：`听透-v{versionName}-debug.apk`，例如 `听透-v1.06-debug.apk`。
- `versionName` 以 `app/build.gradle.kts` 为准，同时保持 `res/values/strings.xml` 中的 `version_label` 和关于弹窗版本号一致。
- 每次发版递增 `versionCode` 并同步更新版本号后再构建、复制到 `dist/`。
