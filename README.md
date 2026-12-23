# 电池健康度 Android

通过 Shizuku 读取手机满电容量、设计容量和循环次数，计算电池健康度。

小米等机型如果普通接口读不到完整数据，会自动抓取系统日志再解析，大约需要 2 到 3 分钟。

## 使用

1. 安装并启动 Shizuku
2. 安装本应用，授权 Shizuku
3. 点「开始检测」

健康度 = 实际满充 ÷ 设计容量。

- 90% 及以上：暂时不用换电池
- 80% 到 90%：先观察续航
- 70% 到 80%：建议更换电池
- 70% 以下：建议尽快更换电池

## 下载

安装包在 [Releases](https://github.com/cvabm/battery-health-android/releases)。

## 编译

```bash
./gradlew assembleDebug
```

需要本机已安装 Android SDK，并在 `local.properties` 里配置 `sdk.dir`。

推送 `v*` 标签后，GitHub Actions 会编译 APK 并上传到对应 Release。

Release 包使用 Android debug 签名，只适合自用安装，不是正式分发版本。

## 许可证

[MIT](LICENSE)
