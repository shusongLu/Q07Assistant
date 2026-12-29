package com.lushu.q07shell;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * caevscore mdbg 原始 AVM 四路鱼眼实时预览。
 *
 * 数据链路：
 *   mdbg camera cycleDumpFrame -> /data/caevs/camera/dump/avm/Caevs_avm_<id>_<idx>.AR24
 *   （周期导出的 1920x1440 YUYV 原始帧，caevsserver 以 root 写入）
 *
 * 由于 caevsserver 以 0600 root 写文件，普通 App 无法直接读取，这里在 dump 目录
 * 预创建未来 frameId 的符号链接，指向 App cache 下的 4 个固定文件（App 自己拥有，
 * root 通过链接写入后 App 仍可读取）。链接只维护当前 frameId 前方一小段窗口，
 * 由 caevscore 的滚动清理自动删除旧链接，退出时再统一清理目录并停止 dump。
 */
final class AvmRawSource {

    private static final String TAG = "Q07AvmRaw";
    static final int SRC_W = 1920;
    static final int SRC_H = 1440;
    static final int RAW_SIZE = SRC_W * SRC_H * 2; // YUYV 4:2:2
    static final int DST_W = 960;
    static final int DST_H = 720;

    private static final String DUMP_DIR = "/data/caevs/camera/dump/avm";
    private static final int DUMP_INTERVAL_MS = 33;
    private static final int LINK_WINDOW = 32;
    // 实测 cycleDumpFrame 的全局 frameId 约 25 个/秒
    private static final long FRAME_ID_RATE = 25L;
    private static final Pattern FRAME_NAME =
            Pattern.compile("Caevs_avm_(\\d+)_(\\d+)\\.AR24");

    interface Listener {
        void onStatus(String msg);
        void onError(String msg);
        void onFrame(Bitmap bmp, int index, float fps);
        void onInfo(int index, float fps);
    }

    private final Context ctx;
    private final File cacheDir;
    private final File dumpDir = new File(DUMP_DIR);
    private final File[] targets = new File[4];
    private final Object lock = new Object();

    private int generation;
    private volatile boolean running;
    private volatile int wantedIndex = -1;
    private volatile Listener listener;
    private Thread worker;

    AvmRawSource(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.cacheDir = new File(this.ctx.getCacheDir(), "q07avm");
    }

    void start(int index, Listener l) {
        synchronized (lock) {
            wantedIndex = index;
            listener = l;
            if (running) return;
            running = true;
            final int gen = ++generation;
            final Thread old = worker;
            Thread t = new Thread(() -> {
                if (old != null) {
                    try {
                        old.join(10000L);
                    } catch (InterruptedException ignored) {
                    }
                }
                synchronized (lock) {
                    if (gen != generation || !running) return;
                }
                runLoop(gen, l);
            }, "q07-avm-raw");
            worker = t;
            t.start();
        }
    }

    void setIndex(int index) {
        wantedIndex = index;
    }

    void stop() {
        synchronized (lock) {
            running = false;
            generation++;
            wantedIndex = -1;
        }
    }

    private boolean active(int gen) {
        synchronized (lock) {
            return running && generation == gen;
        }
    }

    private void finish(int gen) {
        synchronized (lock) {
            if (generation == gen) running = false;
        }
    }

    private void runLoop(int gen, Listener l) {
        boolean cycleStarted = false;
        long startMs = SystemClock.uptimeMillis();
        try {
            if (l == null) l = this.listener;
            if (l == null) return;
            l.onStatus("准备 AVM 原始鱼眼通道…");
            prepareTargets();
            if (!active(gen)) return;
            if (!dumpDir.exists() && !dumpDir.mkdirs()) {
                l.onError("无法访问 AVM dump 目录：" + DUMP_DIR);
                return;
            }
            cleanDir(dumpDir);
            if (!active(gen)) return;

            l.onStatus("启动 AVM 原始鱼眼数据流…");
            // 先清掉可能残留的上一轮 cycle dump，避免 start 返回失败
            runMdbg(4000L, "camera", "cycleDumpFrame",
                    "cameraType=avm", "flag=stop");
            if (!active(gen)) return;
            String out = runMdbg(8000L, "camera", "cycleDumpFrame",
                    "cameraType=avm", "flag=start",
                    "dumpInterval=" + DUMP_INTERVAL_MS, "dumpFrameMaxNum=3");
            Log.i(TAG, "cycleDumpFrame start out=" + shortText(out));
            if (out == null || !out.contains("dump successful")) {
                l.onError("启动 AVM 原始帧失败：" + shortText(out));
                return;
            }
            cycleStarted = true;
            if (!active(gen)) return;

            // 等 caevscore 写出第一组普通文件，拿到当前真实 frameId 作为基准
            long baseId = -1;
            long baseTime = 0;
            long waitStart = SystemClock.uptimeMillis();
            while (active(gen) && SystemClock.uptimeMillis() - waitStart < 4000L) {
                long maxId = scanMaxRegularFrameId();
                if (maxId >= 0) {
                    baseId = maxId;
                    baseTime = SystemClock.uptimeMillis();
                    break;
                }
                Thread.sleep(30L);
            }
            if (!active(gen)) return;
            if (baseId < 0) {
                l.onError("未收到 AVM 原始帧（检查 mdbg / persist.evs.mdbg.switch=1 / caevsserver）");
                return;
            }
            Log.i(TAG, "base frameId=" + baseId);
            long ensuredThrough = baseId;
            long lastCleanedId = baseId;
            long lastLinkRefresh = 0;
            long lastRegularScan = 0;
            int lastLinkedIndex = -1;

            ByteBuffer raw = ByteBuffer.allocateDirect(RAW_SIZE);
            Bitmap[] bmps = new Bitmap[]{
                    Bitmap.createBitmap(DST_W, DST_H, Bitmap.Config.ARGB_8888),
                    Bitmap.createBitmap(DST_W, DST_H, Bitmap.Config.ARGB_8888)
            };
            int bmpNext = 0;
            int lastIndex = -1;
            long lastMod = -1;
            long frames = 0;
            long winStart = SystemClock.uptimeMillis();
            long winFrames = 0;
            long lastStatus = winStart;
            boolean warned = false;
            // 抽样指纹：caevscore 写入后目标文件 mtime 可能延迟约 1 秒才刷新，
            // 只靠 mtime 会把 5fps 削成 1fps；抽几段字节变化即可及时发现新帧。
            RandomAccessFile fpRaf = null;
            int fpIndex = -1;
            byte[] fpLast = null;
            byte[] fpNow = new byte[4 * 32];
            final int[] fpOffsets = {0, RAW_SIZE / 3, RAW_SIZE * 2 / 3, RAW_SIZE - 32};

            while (active(gen)) {
                long now = SystemClock.uptimeMillis();
                int idx = wantedIndex;
                if (idx < 0 || idx > 3) {
                    Thread.sleep(20L);
                    continue;
                }
                // 偶尔扫描一次普通文件：若估算落后导致漏帧，就重新校准基准
                if (now - lastRegularScan >= 300L) {
                    lastRegularScan = now;
                    long regId = scanMaxRegularFrameId();
                    if (regId >= 0) {
                        long estNow = baseId + (now - baseTime) * FRAME_ID_RATE / 1000L;
                        if (regId > estNow + 1) {
                            baseId = regId;
                            baseTime = now;
                            Log.i(TAG, "recalibrate frameId=" + regId);
                        }
                    }
                }
                long est = baseId + (now - baseTime) * FRAME_ID_RATE / 1000L;
                if (est < baseId) est = baseId;
                // 切换视角时重写未来窗口链接：只有当前视角写 App 缓存，其余 3 路写 /dev/null，
                // 避免 4 路原始帧同时落盘把预览帧率拖到 5fps。
                if (idx != lastLinkedIndex) {
                    long from = Math.max(baseId + 1, est - 4);
                    long to = Math.max(ensuredThrough, est + LINK_WINDOW);
                    createSymlinks(from, to, gen, idx);
                    ensuredThrough = to;
                    lastLinkedIndex = idx;
                }
                // 按 frameId 速率提前铺好未来一段符号链接
                if (now - lastLinkRefresh >= 50L) {
                    lastLinkRefresh = now;
                    long to = est + LINK_WINDOW;
                    if (to > ensuredThrough) {
                        long from = Math.max(ensuredThrough + 1, est - 4);
                        createSymlinks(from, to, gen, idx);
                        ensuredThrough = to;
                    }
                    // caevscore 只清理它自己写出的普通文件，不清理我们预建的链接；
                    // 这里主动删掉已过去很久的链接，避免 dump 目录无限增长。
                    long cleanTo = est - 64;
                    if (cleanTo > lastCleanedId) {
                        deleteSymlinks(lastCleanedId + 1, cleanTo);
                        lastCleanedId = cleanTo;
                    }
                }

                if (idx != lastIndex) {
                    lastIndex = idx;
                    lastMod = -1;
                    fpLast = null;
                    if (fpRaf != null) {
                        try {
                            fpRaf.close();
                        } catch (Throwable ignored) {
                        }
                        fpRaf = null;
                    }
                    try {
                        fpRaf = new RandomAccessFile(targets[idx], "r");
                    } catch (Throwable ignored) {
                    }
                    fpIndex = idx;
                }
                File tf = targets[idx];
                long len = tf.length();
                long mod = tf.lastModified();
                boolean fpChanged = false;
                if (fpLast == null && len == RAW_SIZE) {
                    fpChanged = true;
                }
                if (len == RAW_SIZE && fpRaf != null && fpIndex == idx) {
                    try {
                        for (int k = 0; k < 4; k++) {
                            fpRaf.seek(fpOffsets[k]);
                            fpRaf.readFully(fpNow, k * 32, 32);
                        }
                        fpChanged = fpLast == null || !Arrays.equals(fpNow, fpLast);
                    } catch (Throwable ignored) {
                    }
                }
                if (len == RAW_SIZE && (mod != lastMod || fpChanged)) {
                    if (readFull(tf, raw)) {
                        Bitmap dst = bmps[bmpNext];
                        if (AvmRawYuv.convert(raw, SRC_W, SRC_H, dst)) {
                            lastMod = mod;
                            fpLast = Arrays.copyOf(fpNow, fpNow.length);
                            bmpNext ^= 1;
                            frames++;
                            winFrames++;
                            now = SystemClock.uptimeMillis();
                            float fps = winFrames * 1000f / Math.max(1, now - winStart);
                            l.onFrame(dst, idx, fps);
                        }
                    }
                }

                now = SystemClock.uptimeMillis();
                if (now - lastStatus >= 1000L) {
                    float fps = winFrames * 1000f / Math.max(1, now - winStart);
                    if (frames > 0) l.onInfo(idx, fps);
                    if (frames == 0 && !warned && now - startMs > 5000L) {
                        warned = true;
                        l.onError("未收到 AVM 原始帧（检查 mdbg / persist.evs.mdbg.switch=1 / caevsserver）");
                    }
                    winStart = now;
                    winFrames = 0;
                    lastStatus = now;
                }
                Thread.sleep(20L);
            }
            if (fpRaf != null) {
                try {
                    fpRaf.close();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "raw preview", t);
            try {
                Listener ll = listener;
                if (ll != null) ll.onError("AVM 原始预览异常：" + t);
            } catch (Throwable ignored) {
            }
        } finally {
            if (cycleStarted) {
                runMdbg(6000L, "camera", "cycleDumpFrame",
                        "cameraType=avm", "flag=stop");
            }
            cleanDir(dumpDir);
            finish(gen);
        }
    }

    private void prepareTargets() throws Exception {
        if (!cacheDir.exists() && !cacheDir.mkdirs()) {
            throw new IllegalStateException("cache dir unavailable: " + cacheDir);
        }
        for (int i = 0; i < 4; i++) {
            File f = new File(cacheDir, "live_" + i + ".raw");
            // 重新创建，确保是 App 所有（root 写入后权限/属主不变）
            f.delete();
            if (!f.createNewFile()) throw new IllegalStateException("create " + f);
            targets[i] = f;
        }
    }

    private long scanMaxRegularFrameId() {
        File[] files = dumpDir.listFiles();
        if (files == null) return -1;
        long max = -1;
        for (File f : files) {
            Matcher m = FRAME_NAME.matcher(f.getName());
            if (!m.matches()) continue;
            try {
                // 跳过我们自己预建的符号链接，只看 caevscore 写出的普通文件
                StructStat st = Os.lstat(f.getAbsolutePath());
                if (OsConstants.S_ISLNK(st.st_mode)) continue;
                long v = Long.parseLong(m.group(1));
                if (v > max) max = v;
            } catch (Throwable ignored) {
            }
        }
        return max;
    }

    private void createSymlinks(long start, long end, int gen, int activeIndex) {
        for (long id = start; id <= end; id++) {
            if ((id & 0x3FL) == 0 && !active(gen)) return;
            for (int i = 0; i < 4; i++) {
                String linkPath = new File(dumpDir, "Caevs_avm_" + id + "_" + i + ".AR24")
                        .getAbsolutePath();
                String target = (i == activeIndex)
                        ? targets[i].getAbsolutePath() : "/dev/null";
                try {
                    Os.symlink(target, linkPath);
                } catch (Throwable t) {
                    // 已存在（极少数竞态下是 caevscore 刚写出的普通文件）：删掉补链接
                    try {
                        File link = new File(linkPath);
                        link.delete();
                        Os.symlink(target, linkPath);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private void deleteSymlinks(long start, long end) {
        for (long id = start; id <= end; id++) {
            for (int i = 0; i < 4; i++) {
                File link = new File(dumpDir, "Caevs_avm_" + id + "_" + i + ".AR24");
                try {
                    StructStat st = Os.lstat(link.getAbsolutePath());
                    if (OsConstants.S_ISLNK(st.st_mode)) link.delete();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void cleanDir(File dir) {
        try {
            if (!dir.exists()) return;
            File[] old = dir.listFiles();
            if (old == null) return;
            for (File f : old) {
                try {
                    f.delete();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean readFull(File file, ByteBuffer dst) {
        dst.clear();
        try (FileInputStream in = new FileInputStream(file)) {
            FileChannel ch = in.getChannel();
            while (dst.hasRemaining()) {
                int n = ch.read(dst);
                if (n <= 0) break;
            }
            return !dst.hasRemaining();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String runMdbg(long timeoutMs, String... args) {
        List<String> cmd = new ArrayList<>();
        cmd.add("/system/bin/mdbg");
        for (String a : args) cmd.add(a);
        Process p = null;
        try {
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            boolean done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!done) {
                try {
                    p.destroyForcibly();
                } catch (Throwable ignored) {
                }
                return "";
            }
            InputStream in = p.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        } catch (Throwable t) {
            Log.w(TAG, "mdbg " + args[0] + " " + args[1] + ": " + t);
            return "";
        } finally {
            if (p != null) {
                try {
                    p.getInputStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.getErrorStream().close();
                } catch (Throwable ignored) {
                }
                try {
                    p.getOutputStream().close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String shortText(String s) {
        if (s == null) return "";
        s = s.replace('\r', ' ').replace('\n', ' ').trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
