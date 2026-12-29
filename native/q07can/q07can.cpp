// Q07 Assistant: read the BCU SOH from the vehicle CAN2DDS stream.
//
// The public SoA interface (BcuOperPrmInfo / 0x419307) does not contain SOH.
// The BCU does broadcast it on CAN 0x2A5 (BcuSoh, 10 bit, 0.1% units). That
// frame is exposed to the IVI as a DDS event by the vendor SoA bridge
// (Basc_CAN2DDSVIU1_Ntf_CANInfo). We subscribe to the same event and decode only
// the BcuSoh field. The vendor libraries are loaded at runtime so this file can
// be rebuilt without their headers/SDK.

#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <functional>
#include <mutex>
#include <string>

#define LOG_TAG "Q07CanSoh"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// Only the first fields are accessed: +4 = byte length, +8 = byte pointer.
struct CAN2DDS_ARRAY_Struct {
    uint32_t f0;
    uint32_t len;
    const uint8_t *data;
    uint64_t f16;
};

std::atomic<int> g_state{0};          // 0=new, 1=starting, 2=started, -1=failed
std::atomic<int> g_soh_tenths{-1};    // raw BcuSoh; 0.1% units
std::atomic<int64_t> g_soh_at_ms{0};
std::mutex g_err_mutex;
std::string g_last_error;
std::string g_load_note;

void setError(const std::string &s) {
    {
        std::lock_guard<std::mutex> lock(g_err_mutex);
        g_last_error = s;
    }
    LOGE("%s", s.c_str());
}

int64_t monoMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

void *loadLib(const char *soname, const char *abs_path) {
    // First try the normal soname search (also finds libraries bundled in the
    // APK jniLibs directory). Then fall back to the vendor path on this unit.
    void *h = dlopen(soname, RTLD_NOW | RTLD_GLOBAL);
    if (h) return h;
    const char *first = dlerror();
    std::string first_err = first ? first : "";
    h = dlopen(abs_path, RTLD_NOW | RTLD_GLOBAL);
    if (!h) {
        const char *second = dlerror();
        g_load_note += std::string(soname) + ": " + first_err + " | "
                + (second ? second : "") + "\n";
    }
    return h;
}

// The record layout below follows the vendor CanDdsSigMge::parseDdsCanMsgData:
// byte 0 is a batch header; every following record is
//   [7 bytes timestamp/header][1 byte counter]
//   [1 byte CAN id high][1 byte CAN id low][1 byte DLC][DLC bytes payload]
// For extended IDs (id high >= 8) the record length is 13 + 16-bit length.
void parseCanDdsBuffer(const uint8_t *d, uint32_t n) {
    if (!d || n < 14) return;
    uint32_t off = 1; // skip the batch header byte
    while ((uint64_t)off + 13 <= n) {
        uint8_t id_hi = d[off + 9];
        if (id_hi >= 8) {
            uint32_t len = ((uint32_t)d[off + 11] << 8) | d[off + 12];
            if (len > n - off - 13) return;
            off += 13 + len;
            continue;
        }
        uint16_t can_id = ((uint16_t)id_hi << 8) | d[off + 10];
        uint8_t dlc = d[off + 11];
        if ((uint64_t)off + 12 + dlc > n) return;
        if (can_id == 0x02A5 && dlc >= 36) {
            const uint8_t *p = d + off + 12;
            // BcuSoh: CAN 0x2A5, start bit 272 (byte 34, bit 0), 10 bit,
            // little-endian bits, 0.1% per LSB. The vendor decoder reads the
            // first byte and then the low bits of the byte before it.
            int raw = (int)p[34] | ((int)(p[33] & 0x03) << 8);
            if (raw > 0 && raw <= 1000) {
                g_soh_tenths.store(raw, std::memory_order_relaxed);
                g_soh_at_ms.store(monoMs(), std::memory_order_relaxed);
            }
        }
        off += 12u + dlc;
    }
}

void onCanEvent(const CAN2DDS_ARRAY_Struct &msg) {
    if (msg.data && msg.len) parseCanDdsBuffer(msg.data, msg.len);
}

} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_lushu_plugin_CanSoh_nativeStart(JNIEnv *, jclass) {
    int expected = 0;
    if (!g_state.compare_exchange_strong(expected, 1)) {
        return g_state.load() == 2 ? 0 : -1;
    }
    g_load_note.clear();

    // libsoaBridge needs libddsc (and the DDS type support in it). Try the
    // bundled/app names first, then the vendor directory. These are best-effort
    // preloads; the actual libraries are opened below.
    loadLib("libddsc.so", "/vendor/lib64/libddsc.so");
    loadLib("libprotobuf-cpp-lite-3.9.1.so", "/vendor/lib64/libprotobuf-cpp-lite-3.9.1.so");

    void *h_soa = loadLib("libsoaBridge.so", "/vendor/lib64/libsoaBridge.so");
    if (!h_soa) {
        setError("load libsoaBridge failed: " + g_load_note);
        g_state.store(-1);
        return -1;
    }
    void *h_recv = loadLib("libdatacollectrecv.so", "/vendor/lib64/libdatacollectrecv.so");
    if (!h_recv) {
        setError("load libdatacollectrecv failed: " + g_load_note);
        g_state.store(-1);
        return -1;
    }

    // Constructing Can2DdsViu1 calls Basc_CAN2DDSVIU1_Proxy::get_instance()->init()
    // with the vendor's own service name. The object is intentionally kept alive
    // for process lifetime.
    auto ctor = reinterpret_cast<void (*)(void *)>(dlsym(h_recv, "_ZN11Can2DdsViu1C1Ev"));
    if (!ctor) {
        setError(std::string("dlsym Can2DdsViu1 ctor: ") + dlerror());
        g_state.store(-1);
        return -1;
    }
    void *viu = std::calloc(1, 64);
    if (!viu) {
        setError("calloc viu failed");
        g_state.store(-1);
        return -1;
    }
    ctor(viu);

    auto get_instance = reinterpret_cast<void *(*)()>(dlsym(h_soa,
            "_ZN3com7changan10carControl12BasicService5proxy22Basc_CAN2DDSVIU1_Proxy12get_instanceEv"));
    if (!get_instance) {
        setError(std::string("dlsym CAN2DDS proxy: ") + dlerror());
        g_state.store(-1);
        return -1;
    }
    void *proxy = get_instance();
    if (!proxy) {
        setError("CAN2DDS proxy is null");
        g_state.store(-1);
        return -1;
    }

    auto set_handler = reinterpret_cast<void (*)(
            void *, const std::function<void(const CAN2DDS_ARRAY_Struct &)> *)>(dlsym(h_recv,
            "_ZN3com7changan10carControl12BasicService5proxy6events28Basc_CAN2DDSVIU1_Ntf_CANInfo"
            "19set_receive_handlerERKNSt6__ndk18functionIFvRK20CAN2DDS_ARRAY_StructEEE"));
    if (!set_handler) {
        setError(std::string("dlsym CAN2DDS receive handler: ") + dlerror());
        g_state.store(-1);
        return -1;
    }

    // The generated proxy embeds its event object at +0x78. This offset is
    // stable for this vehicle's vendor libsoaBridge build (the same offset is
    // used by the vendor Can2DdsViu1 constructor we just called).
    auto *fn = new std::function<void(const CAN2DDS_ARRAY_Struct &)>(onCanEvent);
    set_handler(reinterpret_cast<uint8_t *>(proxy) + 0x78, fn);

    if (g_load_note.empty()) {
        LOGI("CAN2DDS Viu1 subscription installed");
    } else {
        LOGI("CAN2DDS Viu1 subscription installed; preload notes: %s", g_load_note.c_str());
    }
    g_state.store(2);
    return 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_lushu_plugin_CanSoh_nativeSohTenths(JNIEnv *, jclass) {
    int raw = g_soh_tenths.load(std::memory_order_relaxed);
    if (raw <= 0) return -1;
    int64_t at = g_soh_at_ms.load(std::memory_order_relaxed);
    if (at <= 0 || monoMs() - at > 30000) return -1; // no BCU frame for 30 s
    return raw;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_lushu_plugin_CanSoh_nativeLastError(JNIEnv *env, jclass) {
    std::string s;
    {
        std::lock_guard<std::mutex> lock(g_err_mutex);
        s = g_last_error;
    }
    return env->NewStringUTF(s.c_str());
}
