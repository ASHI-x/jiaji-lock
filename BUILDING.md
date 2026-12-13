# 构建说明

本项目不使用 Gradle，直接用 AAPT2 + javac + d8 + apksigner 打包（脚本见 `build.sh`）。

## 依赖

- JDK 8+（`javac` 支持 `-source 8 -target 8`）
- Android SDK Build-Tools：`aapt2`、`d8`、`apksigner`（放进 PATH）
- `android.jar`（targetSdk 30 / compileSdk 34 均可）
- `libs/` 里的三个 Shizuku jar（已随仓库提供，Apache-2.0，说明见 `libs/README.md`）

## 构建

```bash
# 1) 改 build.sh 顶部的路径与版本
#    VERSION_NAME=2.7.3
#    ANDROID_JAR=/path/to/android.jar
#    BUILD_TOOLS=/path/to/build-tools/34.0.0
# 2) 跑
bash build.sh
# 产物：build/jiaji-lock-<VERSION_NAME>.apk
```

## 签名

仓库**不含签名文件**（`.gitignore` 已排除 `ds.keystore`）。
自己生成一个即可，覆盖安装前请先卸载官方包（签名不同装不上）：

```bash
keytool -genkeypair -keystore my.keystore -alias ds -keyalg RSA -keysize 2048 \
        -validity 36500 -storepass 你的密码 -dname "CN=DS"
```

然后把密码告诉 `build.sh`（二选一，仓库里不保存任何密码）：

```bash
export KS_PASS=你的密码                 # 方式一：环境变量
echo "pass=你的密码" > sign.properties  # 方式二：本地文件（已 gitignore）
```

keystore 路径/别名可以用 `KS=` / `KS_ALIAS=` 覆盖，默认是 `./ds.keystore` 和 `ds`。

## 注意事项

- `targetSdk 30` 是刻意降级（为了后台起前台服务的豁免），不要随手改高
- 代码依赖 Shizuku 的 AIDL，`libs/*.jar` 不要删
- 图标与插画不在 AGPL 许可内，详见 `NOTICE-assets.md`
- 第三方依赖（Shizuku API / 字体）见 `THIRD-PARTY.md`
