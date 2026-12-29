package com.lushu.q07bletest;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {
    private static final String TAG = "Q07BleTest";
    private static final int REQ_PERMISSIONS = 1001;
    private static final long SCAN_MS = 12_000;
    private static final int WANTED_MTU = 247;

    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner scanner;
    private boolean scanning;
    private final Map<String, DeviceEntry> found = new LinkedHashMap<>();
    private final List<DeviceEntry> entries = new ArrayList<>();
    private ArrayAdapter<DeviceEntry> listAdapter;
    private TextView statusView;
    private TextView logView;
    private Button scanButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean refreshScheduled;
    private BluetoothGatt gatt;
    private boolean servicesRequested;
    private boolean servicesDiscovered;

    private static final class DeviceEntry {
        String address;
        String name;
        int rssi;
        boolean connectable;
        String uuidList;
        String vin;
        BluetoothDevice device;

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(name == null || name.isEmpty() ? "(无名)" : name);
            sb.append("  ").append(address);
            sb.append("  RSSI ").append(rssi);
            if (vin != null) sb.append("\nVIN ").append(vin);
            if (uuidList != null && !uuidList.isEmpty()) sb.append("\n").append(uuidList);
            return sb.toString();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        BluetoothManager manager = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        bluetoothAdapter = manager == null ? null : manager.getAdapter();
        if (bluetoothAdapter == null) {
            log("本机没有蓝牙适配器");
        } else {
            log("蓝牙 " + (bluetoothAdapter.isEnabled() ? "已开启" : "未开启")
                    + " · 机型 " + Build.MANUFACTURER + " " + Build.MODEL);
        }
    }

    private View buildUi() {
        final int pad = dp(12);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("Q07 BLE 通道测试 v0.1");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView note = new TextView(this);
        note.setText("只做扫描、连接、MTU、GATT 服务发现；不包含钥匙认证。"
                + "测试前请先强制停止“长安启源”App，并让车辆处于唤醒/可按压状态。");
        note.setTextSize(12);
        note.setPadding(0, dp(4), 0, dp(8));
        root.addView(note);

        statusView = new TextView(this);
        statusView.setText("状态：待机");
        statusView.setTextSize(14);
        statusView.setPadding(0, 0, 0, dp(8));
        root.addView(statusView);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        scanButton = new Button(this);
        scanButton.setText("扫描");
        Button disconnectButton = new Button(this);
        disconnectButton.setText("断开");
        Button copyButton = new Button(this);
        copyButton.setText("复制日志");
        buttons.addView(scanButton, weighted());
        buttons.addView(disconnectButton, weighted());
        buttons.addView(copyButton, weighted());
        root.addView(buttons, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ListView deviceList = new ListView(this);
        listAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, entries);
        deviceList.setAdapter(listAdapter);
        deviceList.setDividerHeight(1);
        root.addView(deviceList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(230)));
        deviceList.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < entries.size()) {
                connectTo(entries.get(position).device);
            }
        });

        ScrollView scrollView = new ScrollView(this);
        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(4), dp(4), dp(4), dp(4));
        scrollView.addView(logView);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        scanButton.setOnClickListener(v -> toggleScan());
        disconnectButton.setOnClickListener(v -> disconnectGatt("用户断开"));
        copyButton.setOnClickListener(v -> copyLog());
        return root;
    }

    private LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void log(String message) {
        Log.i(TAG, message);
        runOnUiThread(() -> {
            if (logView == null) return;
            String line = String.format(Locale.US, "[%1$tH:%1$tM:%1$tS] %2$s\n",
                    System.currentTimeMillis(), message);
            logView.append(line);
        });
    }

    private void setStatus(String text) {
        runOnUiThread(() -> statusView.setText("状态：" + text));
    }

    private boolean hasPermission(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private List<String> missingPermissions() {
        List<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!hasPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        } else if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            missing.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        return missing;
    }

    private void toggleScan() {
        if (scanning) {
            stopScan();
            return;
        }
        if (bluetoothAdapter == null) {
            log("本机没有蓝牙适配器");
            return;
        }
        if (!bluetoothAdapter.isEnabled()) {
            log("蓝牙未开启，请先打开蓝牙");
            return;
        }
        List<String> missing = missingPermissions();
        if (!missing.isEmpty()) {
            log("申请权限：" + missing);
            requestPermissions(missing.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        startScan();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        boolean allGranted = grantResults.length > 0;
        for (int result : grantResults) {
            if (result != PackageManager.PERMISSION_GRANTED) {
                allGranted = false;
                break;
            }
        }
        if (allGranted) {
            startScan();
        } else {
            log("权限被拒绝，无法扫描 BLE");
        }
    }

    private void startScan() {
        scanner = bluetoothAdapter.getBluetoothLeScanner();
        if (scanner == null) {
            log("BluetoothLeScanner 不可用");
            return;
        }
        found.clear();
        entries.clear();
        listAdapter.notifyDataSetChanged();
        ScanSettings settings;
        try {
            ScanSettings.Builder builder = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setLegacy(false);
                builder.setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED);
            }
            settings = builder.build();
        } catch (Throwable t) {
            settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
        }
        try {
            scanner.startScan(null, settings, scanCallback);
        } catch (SecurityException e) {
            log("扫描无权限：" + e.getMessage());
            return;
        } catch (Throwable t) {
            log("scan 启动失败：" + t);
            return;
        }
        scanning = true;
        scanButton.setText("停止");
        setStatus("扫描中");
        log("开始扫描 " + (SCAN_MS / 1000) + " 秒（legacy=false / all PHY）");
        handler.postDelayed(scanTimeout, SCAN_MS);
    }

    private final Runnable scanTimeout = new Runnable() {
        @Override
        public void run() {
            stopScan();
        }
    };

    private void stopScan() {
        if (!scanning) return;
        scanning = false;
        handler.removeCallbacks(scanTimeout);
        scanButton.setText("扫描");
        try {
            if (scanner != null) scanner.stopScan(scanCallback);
        } catch (Throwable t) {
            log("停止扫描异常：" + t);
        }
        setStatus("待机");
        log("停止扫描，共发现 " + found.size() + " 台 BLE 设备");
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            handleScanResult(result);
        }

        @Override
        public void onBatchScanResults(List<ScanResult> results) {
            for (ScanResult result : results) handleScanResult(result);
        }

        @Override
        public void onScanFailed(int errorCode) {
            log("扫描失败，errorCode=" + errorCode);
        }
    };

    private void handleScanResult(ScanResult result) {
        try {
            BluetoothDevice device = result.getDevice();
            String address = device.getAddress();
            ScanRecord record = result.getScanRecord();
            String name = null;
            if (record != null) {
                name = record.getDeviceName();
            }
            if (name == null || name.isEmpty()) {
                try {
                    name = device.getName();
                } catch (Throwable ignored) {
                    name = null;
                }
            }
            String uuidList = serviceUuidList(record);
            String vin = record == null ? null : findVin(record.getBytes());
            DeviceEntry entry = found.get(address);
            boolean first = entry == null;
            if (first) {
                entry = new DeviceEntry();
                entry.address = address;
                entry.device = device;
                found.put(address, entry);
            }
            if (name != null && !name.isEmpty()) entry.name = name;
            entry.rssi = result.getRssi();
            entry.connectable = result.isConnectable();
            if (!uuidList.isEmpty()) entry.uuidList = uuidList;
            if (vin != null) entry.vin = vin;
            if (first) {
                String adv = record == null ? "-" : hex(record.getBytes());
                log("发现 " + entry + " adv=" + adv);
            }
            scheduleListRefresh();
        } catch (Throwable t) {
            log("解析扫描结果异常：" + t);
        }
    }

    private String serviceUuidList(ScanRecord record) {
        if (record == null) return "";
        List<ParcelUuid> uuids = record.getServiceUuids();
        if (uuids == null || uuids.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("UUIDS ");
        for (ParcelUuid uuid : uuids) {
            sb.append(uuid.getUuid()).append(' ');
        }
        return sb.toString().trim();
    }

    private void scheduleListRefresh() {
        if (refreshScheduled) return;
        refreshScheduled = true;
        handler.postDelayed(() -> {
            refreshScheduled = false;
            entries.clear();
            entries.addAll(found.values());
            Collections.sort(entries, (a, b) -> Integer.compare(b.rssi, a.rssi));
            listAdapter.notifyDataSetChanged();
        }, 250);
    }

    private void connectTo(BluetoothDevice device) {
        if (device == null) return;
        stopScan();
        disconnectGatt("切换连接");
        servicesRequested = false;
        servicesDiscovered = false;
        try {
            gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            log("连接无权限：" + e.getMessage());
            return;
        } catch (Throwable t) {
            log("连接失败：" + t);
            return;
        }
        if (gatt == null) {
            log("connectGatt 返回 null");
            return;
        }
        setStatus("连接中 " + device.getAddress());
        log("连接 " + device.getAddress());
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            log("onConnectionStateChange status=" + status + " newState=" + newState);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                setStatus("已连接");
                servicesRequested = false;
                servicesDiscovered = false;
                handler.postDelayed(() -> requestServices(g), 2500);
                boolean requested = false;
                try {
                    requested = g.requestMtu(WANTED_MTU);
                } catch (Throwable t) {
                    log("requestMtu 异常：" + t);
                }
                log("requestMtu(" + WANTED_MTU + ")=" + requested);
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                setStatus("已断开");
                BluetoothGatt current = gatt;
                gatt = null;
                if (current != null) {
                    try {
                        current.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            log("onMtuChanged mtu=" + mtu + " status=" + status);
            requestServices(g);
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            servicesDiscovered = true;
            int count = g.getServices() == null ? 0 : g.getServices().size();
            log("onServicesDiscovered status=" + status + " services=" + count);
            if (status == BluetoothGatt.GATT_SUCCESS) {
                dumpServices(g);
            } else {
                log("服务发现失败，status=" + status);
            }
        }
    };

    private void requestServices(BluetoothGatt g) {
        if (g == null || g != gatt || servicesRequested || servicesDiscovered) return;
        servicesRequested = true;
        try {
            boolean requested = g.discoverServices();
            log("discoverServices()=" + requested);
        } catch (Throwable t) {
            log("discoverServices 异常：" + t);
        }
    }

    private void dumpServices(BluetoothGatt g) {
        List<BluetoothGattService> services = g.getServices();
        if (services == null) return;
        for (BluetoothGattService service : services) {
            log("SERVICE " + service.getUuid()
                    + " type=" + (service.getType() == BluetoothGattService.SERVICE_TYPE_PRIMARY ? "PRIMARY" : "SECONDARY"));
            for (BluetoothGattCharacteristic characteristic : service.getCharacteristics()) {
                log("  CHAR " + characteristic.getUuid()
                        + " props=" + properties(characteristic.getProperties())
                        + " perms=" + characteristic.getPermissions());
                List<BluetoothGattDescriptor> descriptors = characteristic.getDescriptors();
                if (descriptors == null) continue;
                for (BluetoothGattDescriptor descriptor : descriptors) {
                    log("    DESC " + descriptor.getUuid() + " perms=" + descriptor.getPermissions());
                }
            }
        }
    }

    private String properties(int properties) {
        StringBuilder sb = new StringBuilder();
        if ((properties & BluetoothGattCharacteristic.PROPERTY_READ) != 0) sb.append("READ ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) sb.append("WRITE ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) sb.append("WRITE_NO_RESPONSE ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) sb.append("NOTIFY ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) sb.append("INDICATE ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_SIGNED_WRITE) != 0) sb.append("SIGNED_WRITE ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_BROADCAST) != 0) sb.append("BROADCAST ");
        if ((properties & BluetoothGattCharacteristic.PROPERTY_EXTENDED_PROPS) != 0) sb.append("EXTENDED ");
        return sb.toString().trim();
    }

    private void disconnectGatt(String reason) {
        BluetoothGatt current = gatt;
        gatt = null;
        servicesRequested = false;
        servicesDiscovered = false;
        if (current == null) return;
        log("断开连接：" + reason);
        try {
            current.disconnect();
        } catch (Throwable t) {
            log("disconnect 异常：" + t);
        }
        try {
            current.close();
        } catch (Throwable ignored) {
        }
        setStatus("待机");
    }

    private void copyLog() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("Q07 BLE 测试日志", logView.getText()));
        Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
    }

    private static String findVin(byte[] raw) {
        if (raw == null) return null;
        for (int i = 0; i + 17 <= raw.length; i++) {
            boolean ok = true;
            StringBuilder sb = new StringBuilder(17);
            for (int j = 0; j < 17; j++) {
                int c = raw[i + j] & 0xFF;
                if (c >= 'A' && c <= 'Z') {
                    if (c == 'I' || c == 'O' || c == 'Q') {
                        ok = false;
                        break;
                    }
                    sb.append((char) c);
                } else if (c >= '0' && c <= '9') {
                    sb.append((char) c);
                } else {
                    ok = false;
                    break;
                }
            }
            if (ok) return sb.toString();
        }
        return null;
    }

    private static String hex(byte[] bytes) {
        if (bytes == null) return "-";
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopScan();
        disconnectGatt("退出");
        super.onDestroy();
    }
}
