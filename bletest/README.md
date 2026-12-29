# Q07 BLE 测试

独立的 Android 测试 App，只验证手机与 Q07 车端 BLE 的物理通道：

- 扫描 BLE 广播（含 iBeacon / 广播原始数据中的 VIN）
- 连接所选设备，请求 MTU 247
- 列出 GATT 服务、特征、属性和描述符
- 复制完整日志

它**不包含**车钥匙认证（ICCOA / GPDAuth / AUTHAuth），也不会写入或改写车端数据。

测试前：

1. 在系统设置里强制停止「长安启源」App，避免它占用车端 BLE。
2. 让车辆处于唤醒状态（开门、按一下车钥匙或刚解锁）。
3. 安装 `app-debug.apk`，打开后允许蓝牙/附近设备权限，点「扫描」。

说明：官方 Vela 文档中，`system.bluetooth.ble` 的 GATT Client 只有 Xiaomi Watch S5 支持，小米手环 8 Pro / 9 / 9 Pro / 10 均不支持。所以这个 App 先用于手机端验证车端 GATT 通道，不能直接说明手环端可行。
