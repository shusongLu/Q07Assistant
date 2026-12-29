# q07can：从 BCU CAN 读取电池 SOH

`Q07Plugin` 的“动力电池”卡片里的 **电池健康度** 来自 BCU 的 `BcuSoh` 信号：

- CAN ID `0x2A5`，DLC 64，`BcuSoh` 在位 272、长度 10 bit，单位 0.1%
- 车辆侧把它作为 `Basc_CAN2DDSVIU1_Ntf_CANInfo` DDS 事件发到 IVI
- 公开的 SoA `BcuOperPrmInfo`（`0x419307`）里没有 SOH，所以这里订阅的是 CAN2DDS 事件本身

## 实现

- `q07can.cpp`：JNI 库。加载厂商的 `libsoaBridge.so` / `libdatacollectrecv.so`，构造
  `Can2DdsViu1` 建立 CAN2DDS 订阅，再替换 CAN 事件回调，只解析 `0x2A5` 的
  `BcuSoh` 并按 0.1% 存成原子变量；Java 侧每秒读取一次。
- `build.sh`：用本机 clang + Android NDK sysroot 交叉编译，输出
  `carapp/src/main/jniLibs/arm64-v8a/libq07can.so`。本机是 arm64，NDK 自带的
  x86_64 clang 跑不了，所以需要 `apt install clang lld`，脚本默认使用
  `/root/android-sdk/ndk/27.3.13750724`，可用 `NDK_ROOT` 覆盖。

## 厂商库

App 的 `classloader-namespace` 不允许直接 `dlopen("/vendor/lib64/...")`，所以下面四个
厂商库被复制到了 `carapp/src/main/jniLibs/arm64-v8a/`，随 APK 一起打包：

- `libddsc.so`
- `libprotobuf-cpp-lite-3.9.1.so`
- `libsoaBridge.so`
- `libdatacollectrecv.so`

它们来自这台 Q07 的 `/vendor/lib64/`。这不是官方公开 SDK；车辆 OTA 更新后如果
SoA 库的结构变了，需要重新从车上拉取并重新验证。`q07can.cpp` 里使用的
`Basc_CAN2DDSVIU1_Ntf_CANInfo` 事件对象位于代理对象 `+0x78`，也是这个版本的
厂商库布局（与厂商自己的 `Can2DdsViu1` 构造函数一致）。

## CAN2DDS 订阅列表

SOH 帧只有在 VIU 的 CAN2DDS 列表里包含 `0x2A5` 时才会下发。这个列表由
`data-collect-center` 按 `/system/etc/datacollect/tempConfig.txt` 配置，并会保留在
VIU 侧。App 的数据页第一次显示时若 4 秒内还没有 SOH，会短暂拉起
`data-collect-center` 下发订阅；拿到 SOH 后，如果“停用诊断类服务”开关是开着的，
会再把它停回。该开关关闭时则保留 data-collect-center 运行。

## 重新编译

```bash
./native/q07can/build.sh
bash gradlew :carapp:assembleRelease
```
