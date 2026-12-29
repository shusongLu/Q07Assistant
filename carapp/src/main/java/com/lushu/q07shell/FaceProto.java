package com.lushu.q07shell;

import java.nio.charset.StandardCharsets;

/**
 * Q07 前视人脸 POC 的最小 protobuf 编解码。
 *
 * 对应 DMS APK 里的 com.desaysv.imssdk.DsImsPerceptionProto：
 *   DsInput / DsImage / DsCanSignal / DsCtrlSignal
 *   DsOutput / DsImsPerceptionResult / DsFaceInfo / DsRecognitionStatus
 *
 * 只覆盖前视识别需要的字段，避免把 DMS 的 56MB APK 或整套 protobuf 运行时加载进 carapp。
 */
final class FaceProto {
    private FaceProto() {}

    // DsImage.DsFormatEnum.YUV420P_NV12_VALUE
    static final int FORMAT_YUV420P_NV12 = 5;

    // DsRecogStatusEnum
    static final int STATUS_RECOGNIZE_RUNNING = 6;
    static final int STATUS_RECOGNIZE_DONE_FOUND = 7;
    static final int STATUS_RECOGNIZE_DONE_NOT_FOUND = 8;
    static final int STATUS_RECOGNIZE_DONE_TIMEOUT = 9;
    static final int STATUS_RECOGNIZE_DONE_FAKE_FACE = 10;

    static final class Result {
        boolean hasResult;
        boolean hasFaceInfo;
        boolean hasRecognition;
        int isValid = -1;
        int status = -1;
        int statusCode = -1;
        int id = 0;
        String name;
        float confidence = 0f;
        int featureCount = 0;
        String userFeature;

        String statusName() {
            switch (status) {
                case 0: return "NONE";
                case 1: return "REGISTER_RUNNING";
                case 2: return "REGISTER_DONE_SUCCEED";
                case 3: return "REGISTER_DONE_TIMEOUT";
                case 4: return "REGISTER_DONE_FAILED";
                case 5: return "REGISTER_DONE_FAKE_FACE";
                case 6: return "RECOGNIZE_RUNNING";
                case 7: return "RECOGNIZE_DONE_FOUND";
                case 8: return "RECOGNIZE_DONE_NOT_FOUND";
                case 9: return "RECOGNIZE_DONE_TIMEOUT";
                case 10: return "RECOGNIZE_DONE_FAKE_FACE";
                case 11: return "FEATURES_RELOAD";
                case 12: return "FEATURES_DELETE";
                case 13: return "REGISTER_DUPLICATED";
                default: return "UNKNOWN(" + status + ")";
            }
        }

        String statusCodeName() {
            switch (statusCode) {
                case 0: return "FACEID_OK";
                case 1: return "FACEID_WAITING";
                case 2: return "FACEID_NO_FACE";
                case 3: return "FACEID_TRACK_SCORE_LOW";
                case 4: return "FACEID_TOO_BRIGHT";
                case 5: return "FACEID_TOO_DARK";
                case 6: return "FACEID_BLURRED";
                case 7: return "FACEID_FACE_TOO_SMALL";
                case 8: return "FACEID_YAW_TOO_BIG";
                case 9: return "FACEID_PITCH_TOO_BIG";
                case 10: return "FACEID_NON_LIVING";
                case 11: return "FACEID_NOT_FOUND";
                case 12: return "FACEID_OCCLUSION";
                case 13: return "FACEID_LANDMARK_OUTBOUND";
                case 14: return "FACEID_INVALID";
                case 15: return "FACEID_CAMERA_OCCLUSION";
                default: return "UNKNOWN(" + statusCode + ")";
            }
        }
    }

    /** 构造一帧 DsInput。ctrlCommand 为空时表示这一帧只送图、不重复下发识别命令。 */
    static byte[] buildDsInput(int width, int height, int widthStep, int cameraId,
                               long timeStamp, float speed,
                               String ctrlCommand, int ctrlValue, int ctrlExtValue) {
        Writer image = new Writer();
        image.varintField(4, FORMAT_YUV420P_NV12);
        image.varintField(6, width);
        image.varintField(7, height);
        image.varintField(8, widthStep);
        image.varintField(9, timeStamp);
        image.varintField(10, cameraId);

        Writer input = new Writer();
        input.bytesField(1, image.toByteArray());

        if (ctrlCommand != null) {
            Writer ctrl = new Writer();
            ctrl.stringField(1, ctrlCommand);
            ctrl.varintField(2, ctrlValue);
            ctrl.varintField(3, ctrlExtValue);
            input.bytesField(2, ctrl.toByteArray());
        }

        Writer can = new Writer();
        can.floatField(4, speed);
        input.bytesField(4, can.toByteArray());
        return input.toByteArray();
    }

    /** 构造带像素数据的 DsInput（本地离线测试用）。 */
    static byte[] buildDsInputWithPixelData(int width, int height, int widthStep, int format,
                                           int cameraId, long timeStamp, float speed, byte[] pixelData,
                                           String ctrlCommand, int ctrlValue, int ctrlExtValue) {
        Writer image = new Writer();
        image.varintField(4, format);
        if (pixelData != null) image.bytesField(5, pixelData);
        image.varintField(6, width);
        image.varintField(7, height);
        image.varintField(8, widthStep);
        image.varintField(9, timeStamp);
        image.varintField(10, cameraId);

        Writer input = new Writer();
        input.bytesField(1, image.toByteArray());
        if (ctrlCommand != null) {
            Writer ctrl = new Writer();
            ctrl.stringField(1, ctrlCommand);
            ctrl.varintField(2, ctrlValue);
            ctrl.varintField(3, ctrlExtValue);
            input.bytesField(2, ctrl.toByteArray());
        }
        Writer can = new Writer();
        can.floatField(4, speed);
        input.bytesField(4, can.toByteArray());
        return input.toByteArray();
    }

    /** 解析 native 回调的 DsOutput 字节。解析失败返回 null。 */
    static Result parseDsOutput(byte[] data, int len) {
        if (data == null) return null;
        if (len <= 0 || len > data.length) len = data.length;
        Result r = new Result();
        Reader rd = new Reader(data, 0, len);
        try {
            while (rd.p < rd.end) {
                int tag = (int) rd.readVarint();
                int field = tag >>> 3;
                int wire = tag & 7;
                if (field == 2 && wire == 2) {
                    int l = (int) rd.readVarint();
                    int start = rd.p;
                    int end = checkEnd(start, l, rd.end);
                    r.hasResult = true;
                    parseResult(data, start, end, r);
                    rd.p = end;
                } else {
                    rd.skip(wire);
                }
            }
            return r;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void parseResult(byte[] d, int start, int end, Result r) {
        Reader rd = new Reader(d, start, end);
        while (rd.p < rd.end) {
            int tag = (int) rd.readVarint();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == 2) {
                int l = (int) rd.readVarint();
                int s = rd.p;
                int e = checkEnd(s, l, rd.end);
                r.hasFaceInfo = true;
                parseFaceInfo(d, s, e, r);
                rd.p = e;
            } else {
                rd.skip(wire);
            }
        }
    }

    private static void parseFaceInfo(byte[] d, int start, int end, Result r) {
        Reader rd = new Reader(d, start, end);
        while (rd.p < rd.end) {
            int tag = (int) rd.readVarint();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == 0) {
                r.isValid = (int) rd.readVarint();
            } else if (field == 20 && wire == 2) {
                int l = (int) rd.readVarint();
                int s = rd.p;
                int e = checkEnd(s, l, rd.end);
                r.hasRecognition = true;
                parseRecognition(d, s, e, r);
                rd.p = e;
            } else {
                rd.skip(wire);
            }
        }
    }

    private static void parseRecognition(byte[] d, int start, int end, Result r) {
        Reader rd = new Reader(d, start, end);
        float[] feature = new float[0];
        while (rd.p < rd.end) {
            int tag = (int) rd.readVarint();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1 && wire == 0) {
                r.status = (int) rd.readVarint();
            } else if (field == 2 && wire == 0) {
                r.statusCode = (int) rd.readVarint();
            } else if (field == 3 && wire == 0) {
                r.id = (int) rd.readVarint();
            } else if (field == 4 && wire == 2) {
                r.name = rd.readString();
            } else if (field == 5 && wire == 5) {
                r.confidence = rd.readFloat();
            } else if (field == 6 && wire == 2) {
                int l = (int) rd.readVarint();
                int s = rd.p;
                int e = checkEnd(s, l, rd.end);
                int count = (e - s) / 4;
                float[] next = new float[feature.length + count];
                System.arraycopy(feature, 0, next, 0, feature.length);
                for (int i = 0; i < count; i++) {
                    int bits = (d[s + i * 4] & 0xff)
                            | ((d[s + i * 4 + 1] & 0xff) << 8)
                            | ((d[s + i * 4 + 2] & 0xff) << 16)
                            | ((d[s + i * 4 + 3] & 0xff) << 24);
                    next[feature.length + i] = Float.intBitsToFloat(bits);
                }
                feature = next;
                r.featureCount = feature.length;
                rd.p = e;
            } else if (field == 6 && wire == 5) {
                float[] next = new float[feature.length + 1];
                System.arraycopy(feature, 0, next, 0, feature.length);
                next[feature.length] = rd.readFloat();
                feature = next;
                r.featureCount = feature.length;
            } else if (field == 10 && wire == 2) {
                r.userFeature = rd.readString();
            } else {
                rd.skip(wire);
            }
        }
    }

    private static int checkEnd(int start, int len, int end) {
        if (len < 0 || start > end - len) throw new IllegalArgumentException("bad len " + len);
        return start + len;
    }

    private static final class Writer {
        private byte[] buf = new byte[256];
        private int n;

        private void ensure(int add) {
            if (n + add <= buf.length) return;
            int cap = buf.length;
            while (cap < n + add) cap <<= 1;
            byte[] nb = new byte[cap];
            System.arraycopy(buf, 0, nb, 0, n);
            buf = nb;
        }

        void varint(long v) {
            ensure(10);
            while ((v & ~0x7fL) != 0) {
                buf[n++] = (byte) ((v & 0x7f) | 0x80);
                v >>>= 7;
            }
            buf[n++] = (byte) v;
        }

        void tag(int field, int wire) {
            varint(((long) field << 3) | wire);
        }

        void varintField(int field, long v) {
            tag(field, 0);
            varint(v);
        }

        void fixed32Field(int field, int bits) {
            tag(field, 5);
            ensure(4);
            buf[n++] = (byte) bits;
            buf[n++] = (byte) (bits >>> 8);
            buf[n++] = (byte) (bits >>> 16);
            buf[n++] = (byte) (bits >>> 24);
        }

        void floatField(int field, float f) {
            fixed32Field(field, Float.floatToRawIntBits(f));
        }

        void bytesField(int field, byte[] b) {
            tag(field, 2);
            varint(b.length);
            ensure(b.length);
            System.arraycopy(b, 0, buf, n, b.length);
            n += b.length;
        }

        void stringField(int field, String s) {
            bytesField(field, s.getBytes(StandardCharsets.UTF_8));
        }

        byte[] toByteArray() {
            byte[] out = new byte[n];
            System.arraycopy(buf, 0, out, 0, n);
            return out;
        }
    }

    private static final class Reader {
        final byte[] d;
        int p;
        final int end;

        Reader(byte[] d, int start, int end) {
            this.d = d;
            this.p = start;
            this.end = end;
        }

        long readVarint() {
            long result = 0;
            int shift = 0;
            while (p < end) {
                int b = d[p++] & 0xff;
                result |= (long) (b & 0x7f) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
                if (shift > 63) throw new IllegalArgumentException("varint too long");
            }
            throw new IllegalArgumentException("truncated varint");
        }

        int readFixed32() {
            if (p + 4 > end) throw new IllegalArgumentException("truncated fixed32");
            int v = (d[p] & 0xff)
                    | ((d[p + 1] & 0xff) << 8)
                    | ((d[p + 2] & 0xff) << 16)
                    | ((d[p + 3] & 0xff) << 24);
            p += 4;
            return v;
        }

        float readFloat() {
            return Float.intBitsToFloat(readFixed32());
        }

        String readString() {
            int l = (int) readVarint();
            if (l < 0 || p > end - l) throw new IllegalArgumentException("bad string len");
            String s = new String(d, p, l, StandardCharsets.UTF_8);
            p += l;
            return s;
        }

        void skip(int wire) {
            switch (wire) {
                case 0:
                    readVarint();
                    return;
                case 1:
                    if (p > end - 8) throw new IllegalArgumentException("truncated 64bit");
                    p += 8;
                    return;
                case 2: {
                    int l = (int) readVarint();
                    if (l < 0 || p > end - l) throw new IllegalArgumentException("bad len");
                    p += l;
                    return;
                }
                case 5:
                    if (p > end - 4) throw new IllegalArgumentException("truncated 32bit");
                    p += 4;
                    return;
                default:
                    throw new IllegalArgumentException("unsupported wire " + wire);
            }
        }
    }
}
